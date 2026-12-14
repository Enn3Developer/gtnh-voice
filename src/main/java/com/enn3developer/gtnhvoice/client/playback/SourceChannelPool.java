package com.enn3developer.gtnhvoice.client.playback;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;

import org.lwjgl.openal.AL10;

import com.enn3developer.gtnhvoice.GtnhVoice;

import me.eigenraven.lwjgl3ify.api.Lwjgl3Aware;

/**
 * Owns the playback thread's per-source AL channels: create/destroy/reset/gain, per-iteration pump, and
 * whole-map teardown. All instance state is thread-confined to the playback thread.
 */
@Lwjgl3Aware
final class SourceChannelPool {

    static final int SAMPLE_RATE = 48_000;
    static final int BUFFER_POOL_SIZE = 6;
    private static final float REFERENCE_DISTANCE = 1.0f;
    private static final float ROLLOFF_FACTOR = 1.0f;
    private static final float MAX_GAIN = 2.0f;
    private static final int PRIME_BUFFERS = 2;
    private static final long TAIL_FLUSH_MILLIS = 60L;

    private final LifecycleEventDispatcher dispatcher;
    final Map<UUID, SourceChannel> sourceChannels = new HashMap<>();

    SourceChannelPool(PlaybackManager manager, LifecycleEventDispatcher dispatcher) {
        this.dispatcher = dispatcher;
    }

    boolean isEmpty() {
        return sourceChannels.isEmpty();
    }

    Map<UUID, SourceChannel> channelsView() {
        return sourceChannels;
    }

    void createSourceChannel(UUID sourceId, PlaybackManager.SourceState state, int distance, float gain) {
        if (sourceChannels.containsKey(sourceId)) return;

        int source = AL10.alGenSources();
        if (!AlDebug.checkAlError("alGenSources")) return;

        AL10.alSourcef(source, AL10.AL_REFERENCE_DISTANCE, REFERENCE_DISTANCE);
        AL10.alSourcef(source, AL10.AL_MAX_DISTANCE, distance);
        AL10.alSourcef(source, AL10.AL_ROLLOFF_FACTOR, ROLLOFF_FACTOR);
        AL10.alSourcef(source, AL10.AL_MAX_GAIN, MAX_GAIN);
        AL10.alSourcef(source, AL10.AL_GAIN, gain);

        int[] bufferIds = new int[BUFFER_POOL_SIZE];
        AL10.alGenBuffers(bufferIds);
        if (!AlDebug.checkAlError("alGenBuffers")) {
            AL10.alDeleteSources(source);
            return;
        }

        sourceChannels.put(sourceId, new SourceChannel(source, bufferIds, state));
        dispatcher.fireSourceCreated(sourceId, source);
        GtnhVoice.LOG.debug("[Playback] AL source created for sourceId={} gain={}", sourceId, gain);
    }

    void applyGain(UUID sourceId, float gain) {
        SourceChannel channel = sourceChannels.get(sourceId);
        if (channel == null) return;

        AL10.alSourcef(channel.alSource, AL10.AL_GAIN, gain);
        AlDebug.checkAlError("applyGain");
    }

    void destroySourceChannel(UUID sourceId) {
        SourceChannel channel = sourceChannels.remove(sourceId);
        if (channel == null) return;

        dispatcher.fireSourceDestroying(sourceId, channel.alSource);
        stopAndFlush(channel);
        AL10.alDeleteSources(channel.alSource);
        AL10.alDeleteBuffers(channel.bufferIds);
        AlDebug.checkAlError("destroySourceChannel");
        GtnhVoice.LOG.debug("[Playback] AL source destroyed for sourceId={}", sourceId);
    }

    void resetSourceChannel(UUID sourceId) {
        SourceChannel channel = sourceChannels.get(sourceId);
        if (channel == null) return;

        stopAndFlush(channel);
        GtnhVoice.LOG.debug("[Playback] AL source reset for sourceId={}", sourceId);
    }

    /**
     * Pumps one AL source channel. Returns {@code true} if any buffer activity occurred (used by
     * {@link PlaybackThread} to pace its sleep interval).
     */
    boolean pumpSourceChannel(UUID sourceId, SourceChannel channel, long now) {
        boolean active = false;

        int processed = AL10.alGetSourcei(channel.alSource, AL10.AL_BUFFERS_PROCESSED);
        if (processed > 0) {
            for (int i = 0; i < processed; i++) {
                channel.pushFreeBuffer(AL10.alSourceUnqueueBuffers(channel.alSource));
            }
            AlDebug.checkAlError("alSourceUnqueueBuffers");
            active = true;
        }

        int state = AL10.alGetSourcei(channel.alSource, AL10.AL_SOURCE_STATE);
        if (state == AL10.AL_STOPPED) {
            int leftoverQueued = AL10.alGetSourcei(channel.alSource, AL10.AL_BUFFERS_QUEUED);
            if (leftoverQueued > 0) {
                GtnhVoice.LOG.warn(
                    "[Playback] sourceId={} found STOPPED with {} buffers still queued after unqueue",
                    sourceId,
                    leftoverQueued);
            }
            channel.underruns++;
            AL10.alSourceRewind(channel.alSource);
            AlDebug.checkAlError("alSourceRewind");
            state = AL10.AL_INITIAL;
        }

        PlaybackManager.SourceState shared = channel.state;
        boolean positional = shared.positional;
        if (positional != channel.positional) {
            applySourceMode(channel, sourceId, positional);
            if (positional) channel.lastAppliedPositionVersion = -1L;
        }

        if (channel.positional) {
            long posVer = shared.positionVersion;
            if (posVer != channel.lastAppliedPositionVersion) {
                AL10.alSource3f(
                    channel.alSource,
                    AL10.AL_POSITION,
                    (float) shared.x,
                    (float) shared.y,
                    (float) shared.z);
                channel.lastAppliedPositionVersion = posVer;
            }
        }

        boolean queuedAny = false;
        while (channel.freeCount > 0) {
            short[] frame = shared.frameQueue.poll();
            if (frame == null) break;

            int bufferId = channel.popFreeBuffer();
            AL10.alBufferData(bufferId, AL10.AL_FORMAT_MONO16, frame, SAMPLE_RATE);
            AL10.alSourceQueueBuffers(channel.alSource, bufferId);
            channel.framesQueued++;
            channel.lastFrameQueuedAtMillis = now;
            queuedAny = true;
        }
        if (queuedAny) {
            AlDebug.checkAlError("alBufferData/alSourceQueueBuffers");
            active = true;
        }

        if (state == AL10.AL_PLAYING) return true;

        int queued = AL10.alGetSourcei(channel.alSource, AL10.AL_BUFFERS_QUEUED);
        if (queued == 0) return active;

        boolean primed = queued >= PRIME_BUFFERS;
        boolean tailFlush = !primed && (now - channel.lastFrameQueuedAtMillis) > TAIL_FLUSH_MILLIS;
        if (!primed && !tailFlush) return active;

        if (tailFlush) {
            GtnhVoice.LOG.debug(
                "[Playback] tail flush sourceId={} queued={} state={}",
                sourceId,
                queued,
                AlDebug.alSourceStateToString(state));
        }
        AL10.alSourcePlay(channel.alSource);
        AlDebug.checkAlError("alSourcePlay");
        return true;
    }

    private void applySourceMode(SourceChannel channel, UUID sourceId, boolean positional) {
        AL10.alSourcei(channel.alSource, AL10.AL_SOURCE_RELATIVE, positional ? AL10.AL_FALSE : AL10.AL_TRUE);
        AL10.alSourcef(channel.alSource, AL10.AL_ROLLOFF_FACTOR, positional ? ROLLOFF_FACTOR : 0f);
        if (!positional) {
            AL10.alSource3f(channel.alSource, AL10.AL_POSITION, 0f, 0f, 0f);
        }
        AlDebug.checkAlError("applySourceMode");

        channel.positional = positional;
        GtnhVoice.LOG.debug("[Playback] Source mode switched for sourceId={} positional={}", sourceId, positional);
    }

    private void stopAndFlush(SourceChannel channel) {
        AL10.alSourceStop(channel.alSource);
        AlDebug.checkAlError("alSourceStop");

        int queued = AL10.alGetSourcei(channel.alSource, AL10.AL_BUFFERS_QUEUED);
        for (int i = 0; i < queued; i++) {
            channel.pushFreeBuffer(AL10.alSourceUnqueueBuffers(channel.alSource));
        }
        AlDebug.checkAlError("stopAndFlush unqueue");

        AL10.alSourceRewind(channel.alSource);
        AlDebug.checkAlError("alSourceRewind");

        channel.lastFrameQueuedAtMillis = 0L;
    }

    void teardownAlSources() {
        for (Iterator<SourceChannel> it = sourceChannels.values()
            .iterator(); it.hasNext();) {
            SourceChannel channel = it.next();
            stopAndFlush(channel);
            AL10.alDeleteSources(channel.alSource);
            AL10.alDeleteBuffers(channel.bufferIds);
            it.remove();
        }
        AlDebug.checkAlError("teardownAlSources");
    }

    void logChannelsThrottled() {
        if (!GtnhVoice.LOG.isDebugEnabled()) return;
        for (Map.Entry<UUID, SourceChannel> entry : sourceChannels.entrySet()) {
            SourceChannel channel = entry.getValue();
            int state = AL10.alGetSourcei(channel.alSource, AL10.AL_SOURCE_STATE);
            int queuedAl = AL10.alGetSourcei(channel.alSource, AL10.AL_BUFFERS_QUEUED);
            GtnhVoice.LOG.debug(
                "[Playback] sourceId={} framesQueued={} underruns={} sourceState={} queuedAl={}",
                entry.getKey(),
                channel.framesQueued,
                channel.underruns,
                AlDebug.alSourceStateToString(state),
                queuedAl);
        }
    }

    static final class SourceChannel {

        final int alSource;
        final int[] bufferIds;
        final int[] freeBuffers;
        int freeCount;
        final PlaybackManager.SourceState state;

        long framesQueued;
        long underruns;
        long lastFrameQueuedAtMillis;
        long lastAppliedPositionVersion = -1L;
        boolean positional = true;

        SourceChannel(int alSource, int[] bufferIds, PlaybackManager.SourceState state) {
            this.alSource = alSource;
            this.bufferIds = bufferIds;
            this.freeBuffers = bufferIds.clone();
            this.freeCount = bufferIds.length;
            this.state = state;
        }

        void pushFreeBuffer(int bufferId) {
            if (freeCount < freeBuffers.length) {
                freeBuffers[freeCount++] = bufferId;
            }
        }

        int popFreeBuffer() {
            return freeBuffers[--freeCount];
        }
    }
}
