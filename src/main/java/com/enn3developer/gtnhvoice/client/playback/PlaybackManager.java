package com.enn3developer.gtnhvoice.client.playback;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import com.enn3developer.gtnhvoice.Config;
import com.enn3developer.gtnhvoice.GtnhVoice;
import com.enn3developer.gtnhvoice.api.client.IAudioLifecycleListener;
import com.enn3developer.gtnhvoice.api.client.IPlaybackFrame;
import com.enn3developer.gtnhvoice.api.client.IPlaybackFrameFilter;
import com.enn3developer.gtnhvoice.api.client.ISourceMetadata;
import com.enn3developer.gtnhvoice.core.api.util.AudioUtil;
import com.enn3developer.gtnhvoice.core.api.util.LogThrottle;

/**
 * Owns the lifecycle of the {@link PlaybackThread} and the per-source frame/position hand-off. Nothing touches
 * OpenAL until {@link #start(String, Config.HrtfMode)} is called. A single dedicated ALC device+context+thread is
 * shared across every
 * {@code VoiceSource} that registers here - each gets its own positioned AL source, not its own device.
 * <p>
 * Frame queues and positions are kept in plain {@link ConcurrentHashMap}s so the hot path ({@link #submit} /
 * {@link #updateSourcePosition}, called from each source's decode thread every ~20ms per active source) never has
 * to cross onto the playback thread. Only the AL object lifecycle (create/destroy/reset) is marshalled onto
 * {@link PlaybackThread} via its command queue, since only that thread may call {@code AL10}/{@code ALC10}
 * functions.
 */
public class PlaybackManager {

    /**
     * Reserved source id for the settings GUI's mic monitor - the local player's own processed mic audio played
     * back through the ordinary per-source pipeline (created non-positional, full gain). Version-0 UUID, so it
     * can never collide with a real player's id, and the server never sends audio for it.
     */
    public static final UUID MIC_MONITOR_SOURCE_ID = new UUID(0L, 0L);

    private static final int QUEUE_CAPACITY = 50; // ~1s of 20ms frames
    private static final int FRAME_SAMPLES = 960; // 20ms @ 48kHz mono
    private static final long FILTER_ERROR_LOG_INTERVAL_MILLIS = 1_000L;
    private static final long SOURCE_LEVEL_STALE_MS = 250L;

    /**
     * Consolidated per-source state shared between the decode/receive threads, render thread (HUD levels), and
     * the OpenAL playback thread. Single map entry per source eliminates parallel-map lookups and per-frame
     * array/record allocations.
     */
    static final class SourceState {

        final BlockingQueue<short[]> frameQueue;
        volatile double x;
        volatile double y;
        volatile double z;
        volatile long positionVersion;
        volatile float gain;
        volatile boolean positional = true;
        volatile float level;
        volatile long levelAtMillis;
        volatile int channelGeneration = -1;

        SourceState(int queueCapacity, float initialGain) {
            this.frameQueue = new ArrayBlockingQueue<>(queueCapacity);
            this.gain = initialGain;
        }
    }

    private final Map<UUID, SourceState> sources = new ConcurrentHashMap<>();
    private final List<PlaybackLifecycleListener> lifecycleListeners = new CopyOnWriteArrayList<>();
    private final List<PlaybackPcmFilter> pcmFilters = new CopyOnWriteArrayList<>();
    private final AtomicLong lastFilterErrorLogMillis = new AtomicLong();

    private volatile int contextGeneration;
    private volatile int requestedAuxiliarySends;
    private volatile float masterVolume = 1f;
    private volatile boolean micMonitorMuting;
    private volatile ListenerSnapshot listenerSnapshot = ListenerSnapshot.ORIGIN;
    private volatile PlaybackThread playbackThread;

    public boolean isPlaying() {
        return playbackThread != null && playbackThread.isAlive();
    }

    public void start(String deviceName, Config.HrtfMode hrtfMode) {
        if (isPlaying()) return;

        sources.clear();
        contextGeneration++;
        listenerSnapshot = ListenerSnapshot.ORIGIN;
        masterVolume = Config.outputVolume / 100f;
        micMonitorMuting = false;
        playbackThread = new PlaybackThread(this, deviceName, hrtfMode);
        playbackThread.start();
        GtnhVoice.LOG
            .info("[Playback] Started (device={}, hrtf={})", deviceName == null ? "<default>" : deviceName, hrtfMode);
    }

    public void stop() {
        if (playbackThread == null) return;

        playbackThread.shutdown();
        try {
            playbackThread.join(2000);
        } catch (InterruptedException e) {
            Thread.currentThread()
                .interrupt();
        }
        playbackThread = null;
        sources.clear();
        GtnhVoice.LOG.info("[Playback] Stopped");
    }

    void bumpContextGeneration() {
        contextGeneration++;
    }

    /**
     * Fast check used by {@code VoiceSource#handleAudio} to avoid re-reading settings and re-entering
     * {@link #createSource} on every audio packet once the AL channel is already live on the current context.
     */
    public boolean isChannelLive(UUID sourceId) {
        SourceState state = sources.get(sourceId);
        return state != null && state.channelGeneration == contextGeneration;
    }

    public void createSource(UUID sourceId, int distance, float gain) {
        createSource(sourceId, distance, gain, QUEUE_CAPACITY);
    }

    public void createSource(UUID sourceId, int distance, float gain, int queueCapacity) {
        if (!isPlaying()) return;

        int gen = contextGeneration;
        SourceState state = sources.get(sourceId);
        if (state != null && state.channelGeneration == gen) return;

        if (state == null) {
            state = sources.computeIfAbsent(sourceId, id -> new SourceState(queueCapacity, gain));
        }
        if (state.channelGeneration == gen) return;

        state.channelGeneration = gen;
        SourceState resolved = state;
        float effective = effectiveGain(resolved, sourceId);
        playbackThread.enqueueCommand(() -> playbackThread.createSourceChannel(sourceId, resolved, distance, effective));
    }

    public void destroySource(UUID sourceId) {
        sources.remove(sourceId);

        if (!isPlaying()) return;
        playbackThread.enqueueCommand(() -> playbackThread.destroySourceChannel(sourceId));
    }

    public void setGain(UUID sourceId, float gain) {
        SourceState state = sources.get(sourceId);
        if (state == null) return;

        state.gain = gain;
        if (!isPlaying()) return;
        float effective = effectiveGain(state, sourceId);
        playbackThread.enqueueCommand(() -> playbackThread.applyGain(sourceId, effective));
    }

    public float masterVolume() {
        return masterVolume;
    }

    public void setMasterVolume(float volume) {
        masterVolume = volume;
    }

    public void setMicMonitorMuting(boolean active) {
        micMonitorMuting = active;
        if (!isPlaying()) return;

        for (Map.Entry<UUID, SourceState> entry : sources.entrySet()) {
            UUID sourceId = entry.getKey();
            if (MIC_MONITOR_SOURCE_ID.equals(sourceId)) continue;
            float effective = effectiveGain(entry.getValue(), sourceId);
            playbackThread.enqueueCommand(() -> playbackThread.applyGain(sourceId, effective));
        }
    }

    private float effectiveGain(SourceState state, UUID sourceId) {
        return micMonitorMuting && !MIC_MONITOR_SOURCE_ID.equals(sourceId) ? 0f : state.gain;
    }

    public void resetSource(UUID sourceId) {
        SourceState state = sources.get(sourceId);
        if (state != null) state.frameQueue.clear();

        if (!isPlaying()) return;
        playbackThread.enqueueCommand(() -> playbackThread.resetSourceChannel(sourceId));
    }

    public void submit(IPlaybackFrame frame, short[] pcm) {
        UUID sourceId = frame.sourceId();
        SourceState state = sources.get(sourceId);
        if (state == null) return;

        pcm = applyPcmFilters(frame, pcm);

        double levelDb = AudioUtil.calculateAudioLevel(pcm, 0, pcm.length);
        float normalized = Math.max(0f, Math.min(1f, (float) ((levelDb + 60.0) / 60.0)));
        state.level = normalized;
        state.levelAtMillis = System.currentTimeMillis();

        BlockingQueue<short[]> queue = state.frameQueue;
        if (!queue.offer(pcm)) {
            queue.poll();
            queue.offer(pcm);
        }
    }

    public boolean offerAddonFrame(UUID sourceId, short[] frame, long timeout, TimeUnit unit)
        throws InterruptedException {
        SourceState state = sources.get(sourceId);
        return state != null && state.frameQueue.offer(frame, timeout, unit);
    }

    public boolean hasSource(UUID sourceId) {
        return sources.containsKey(sourceId);
    }

    public int queuedFrames(UUID sourceId) {
        SourceState state = sources.get(sourceId);
        return state == null ? 0 : state.frameQueue.size();
    }

    public float sourceLevel(UUID sourceId) {
        SourceState state = sources.get(sourceId);
        if (state == null) return 0f;
        return System.currentTimeMillis() - state.levelAtMillis > SOURCE_LEVEL_STALE_MS ? 0f : state.level;
    }

    /**
     * Runs {@code pcm} through the filter chain in registration order, feeding each filter's output to the
     * next; every filter sees the same {@code frame} context. A filter that throws, returns {@code null}, or returns a wrong-length array is skipped for this
     * frame - the current frame continues unfiltered into the rest of the chain - with an error log throttled to
     * one per {@value #FILTER_ERROR_LOG_INTERVAL_MILLIS}ms, mirroring {@code PlaybackThread}'s command isolation
     * (minus its AL error drain, which has no business on this non-AL thread). With no filters registered this
     * is a single {@code isEmpty} check.
     */
    private short[] applyPcmFilters(IPlaybackFrame frame, short[] pcm) {
        if (pcmFilters.isEmpty()) return pcm;

        for (PlaybackPcmFilter filter : pcmFilters) {
            try {
                short[] processed = filter.process(frame, pcm);
                if (processed != null && processed.length == FRAME_SAMPLES) {
                    pcm = processed;
                    continue;
                }
                logFilterFailure(filter, "returned " + describeBadOutput(processed), null);
            } catch (Throwable t) {
                logFilterFailure(filter, "threw", t);
            }
        }
        return pcm;
    }

    private static String describeBadOutput(short[] processed) {
        return processed == null ? "null" : processed.length + " samples instead of " + FRAME_SAMPLES;
    }

    private void logFilterFailure(PlaybackPcmFilter filter, String what, Throwable cause) {
        if (!LogThrottle.shouldLog(lastFilterErrorLogMillis, FILTER_ERROR_LOG_INTERVAL_MILLIS)) return;
        GtnhVoice.LOG.error("[Playback] PCM filter {} {}; skipped for this frame", filter, what, cause);
    }

    public void updateSourcePosition(UUID sourceId, double x, double y, double z) {
        SourceState state = sources.get(sourceId);
        if (state == null) return;
        if (state.x == x && state.y == y && state.z == z) return;

        state.x = x;
        state.y = y;
        state.z = z;
        state.positionVersion++;
    }

    public void setPositional(UUID sourceId, boolean positional) {
        SourceState state = sources.get(sourceId);
        if (state == null) return;
        state.positional = positional;
    }

    Optional<SourceMetadata> sourceMetadata(UUID sourceId) {
        SourceState state = sources.get(sourceId);
        if (state == null) return Optional.empty();

        return Optional.of(new SourceMetadata(state.x, state.y, state.z, state.positional));
    }

    /**
     * Publishes the local player's absolute position/look direction, driving the shared AL listener. Called from
     * the client tick; read by the playback thread every loop iteration.
     */
    public void updateListener(double x, double y, double z, float lookX, float lookY, float lookZ) {
        listenerSnapshot = new ListenerSnapshot(x, y, z, lookX, lookY, lookZ);
    }

    /**
     * Control-API entry point (driven by the settings GUI via {@code AudioDeviceController}): rebuilds the output
     * device and/or HRTF mode live, without tearing down any {@code VoiceSource}. No-op (besides a log line) if
     * playback
     * isn't currently running - the new selection still gets picked up by the next {@link #start}, since callers
     * are expected to persist it to {@link Config} regardless of whether a rebuild happens here.
     */
    public void rebuildOutput(String deviceName, Config.HrtfMode hrtfMode) {
        if (!isPlaying()) {
            GtnhVoice.LOG.info(
                "[Playback] Rebuild requested (device={}, hrtf={}) but playback isn't running; will apply on next start",
                deviceName == null ? "<default>" : deviceName,
                hrtfMode);
            return;
        }

        playbackThread.requestRebuild(deviceName, hrtfMode);
    }

    /**
     * API-backing seam (driven by the addon API's session bridge) for the effective auxiliary-sends requirement
     * across all live addon registrations. Publishes {@code effective} for the next context creation, and - when
     * a context is already live and was built with fewer sends - asks the playback thread to rebuild it so a
     * mid-session registrant is provisioned; a same-or-lower value only updates the stored requirement and never
     * shrinks the live context (the drop applies at the next natural rebuild). Callable from any thread.
     */
    public void updateAuxiliarySends(int effective) {
        requestedAuxiliarySends = effective;

        PlaybackThread thread = playbackThread;
        if (thread != null) thread.requestAuxiliarySendsRebuildIfNeeded(effective);
    }

    /** The auxiliary-sends count the playback thread builds its context with - see {@link #updateAuxiliarySends}. */
    int requestedAuxiliarySends() {
        return requestedAuxiliarySends;
    }

    /**
     * The {@link AudioThreadExecutor} seam a future public {@code runOnAudioThread} addon API will wrap. Every
     * returned executor targets whatever {@link PlaybackThread} is current at submission time (surviving
     * {@link #start}/{@link #stop} cycles) and rejects (returns {@code false}) whenever playback isn't running.
     */
    AudioThreadExecutor audioThreadExecutor() {
        return command -> {
            // Null is a caller bug and must fail the same way whether or not playback is running - don't let
            // the thread-null short-circuit below hide it while the game is in the menu.
            Objects.requireNonNull(command, "command");
            PlaybackThread thread = playbackThread;
            return thread != null && thread.enqueueCommand(command);
        };
    }

    /**
     * API-backing seam for the public client API's {@code runOnAudioThread}: submits {@code command} (non-null,
     * or {@link NullPointerException}) through {@link #audioThreadExecutor()} - see there and
     * {@link AudioThreadExecutor#execute} for the acceptance-not-guarantee and isolation contract. Public only
     * so the API backend outside this package can reach the seam without widening
     * {@link AudioThreadExecutor} itself; internal callers keep using {@link #audioThreadExecutor()}.
     */
    public boolean runOnAudioThread(Runnable command) {
        return audioThreadExecutor().execute(command);
    }

    /**
     * API-backing seam for the public client API's source-metadata query: {@link #sourceMetadata} widened to
     * the public {@link ISourceMetadata} view - same consistency and freshness contract as documented there.
     */
    public Optional<ISourceMetadata> sourceMetadataFor(UUID sourceId) {
        return sourceMetadata(sourceId).map(ISourceMetadata.class::cast);
    }

    /**
     * API-backing seam for the public client API's audio lifecycle listeners (like {@link #runOnAudioThread}):
     * attaches {@code listener}, wrapped in a per-addon isolating adapter attributed to {@code addonName},
     * race-free with respect to real lifecycle events. The registry add AND the catch-up replay run as ONE
     * audio-thread command - see {@link PlaybackThread#replayLiveStateTo} for why that serialization makes
     * replay-vs-real double delivery impossible by construction, with no flags or dedup. When no playback
     * thread is live the command is rejected and nothing is registered - correct: with no session there is
     * nothing to replay, and the session bridge re-wires stored bundles onto the next session's manager.
     * <p>
     * Returns the opaque handle {@link #detachAddonListener} takes; the API backend tracks it per bundle.
     */
    public Object attachAddonListener(String addonName, IAudioLifecycleListener listener) {
        Objects.requireNonNull(addonName, "addonName");
        Objects.requireNonNull(listener, "listener");

        AddonListenerAdapter adapter = new AddonListenerAdapter(addonName, listener);
        // Capture THIS thread instance: the replay must read the state of exactly the thread the command runs
        // on, even across a racing stop()/start() swapping the volatile field.
        PlaybackThread thread = playbackThread;
        if (thread == null) return adapter;

        thread.enqueueCommand(() -> {
            addLifecycleListener(adapter);
            thread.replayLiveStateTo(adapter);
        });
        return adapter;
    }

    /**
     * Detaches a handle returned by {@link #attachAddonListener}. Removal runs as an audio-thread command so
     * it is serialized with every fire site: once the command has run the adapter receives nothing more (one
     * final in-flight event, delivered by a CopyOnWrite iteration already underway when the command ran, is
     * acceptable and part of the contract). A rejected command (no live thread) falls back to a direct
     * registry remove, race-free precisely because with no live playback thread nothing fires.
     */
    public void detachAddonListener(Object handle) {
        AddonListenerAdapter adapter = (AddonListenerAdapter) Objects.requireNonNull(handle, "handle");

        PlaybackThread thread = playbackThread;
        boolean accepted = thread != null && thread.enqueueCommand(() -> removeLifecycleListener(adapter));
        if (!accepted) removeLifecycleListener(adapter);
    }

    /**
     * API-backing seam for the public client API's playback PCM filters (like {@link #runOnAudioThread}):
     * registers {@code filter} wrapped in a per-addon isolating adapter attributed to {@code addonName}. A
     * plain registry add, no audio-thread command: filters have no event-ordering coupling - frames simply
     * start flowing through on the receive path. Returns the opaque handle
     * {@link #detachAddonPlaybackFilter} takes.
     */
    public Object attachAddonPlaybackFilter(String addonName, IPlaybackFrameFilter filter) {
        Objects.requireNonNull(addonName, "addonName");
        Objects.requireNonNull(filter, "filter");

        AddonFilterAdapter adapter = new AddonFilterAdapter(addonName, filter);
        addPcmFilter(adapter);
        return adapter;
    }

    /** Detaches a handle returned by {@link #attachAddonPlaybackFilter}; frames simply stop flowing through. */
    public void detachAddonPlaybackFilter(Object handle) {
        removePcmFilter((AddonFilterAdapter) Objects.requireNonNull(handle, "handle"));
    }

    /**
     * Registers a context lifecycle listener - see {@link PlaybackLifecycleListener} for the threading and
     * pairing contract. Callable from any thread; the registration outlives {@link #start}/{@link #stop} cycles.
     * Registering while a context is already live does NOT retroactively fire {@code contextCreated} - the
     * listener only sees transitions from the next lifecycle event onward.
     */
    void addLifecycleListener(PlaybackLifecycleListener listener) {
        Objects.requireNonNull(listener, "listener");
        lifecycleListeners.add(listener);
    }

    /** Unregisters a previously added lifecycle listener; no-op if it was never registered. */
    void removeLifecycleListener(PlaybackLifecycleListener listener) {
        lifecycleListeners.remove(listener);
    }

    /**
     * Registers a PCM filter on the playback path - see {@link PlaybackPcmFilter} for the threading and failure
     * contract. Callable from any thread; like lifecycle listeners, the registration outlives
     * {@link #start}/{@link #stop} cycles. Chain order is registration order, deterministically - a priority
     * scheme is deliberately not provided until a real consumer needs one.
     */
    void addPcmFilter(PlaybackPcmFilter filter) {
        Objects.requireNonNull(filter, "filter");
        pcmFilters.add(filter);
    }

    /** Unregisters a previously added PCM filter; no-op if it was never registered. */
    void removePcmFilter(PlaybackPcmFilter filter) {
        pcmFilters.remove(filter);
    }

    List<PlaybackLifecycleListener> lifecycleListenersView() {
        return lifecycleListeners;
    }

    Map<UUID, SourceState> sourcesView() {
        return sources;
    }

    ListenerSnapshot currentListenerSnapshot() {
        return listenerSnapshot;
    }
}
