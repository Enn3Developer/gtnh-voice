package com.enn3developer.gtnhvoice.client.source;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

import org.jetbrains.annotations.NotNull;

import com.enn3developer.gtnhvoice.GtnhVoice;
import com.enn3developer.gtnhvoice.client.PlayerVoiceSettings;
import com.enn3developer.gtnhvoice.client.playback.PlaybackFrame;
import com.enn3developer.gtnhvoice.client.playback.PlaybackManager;
import com.enn3developer.gtnhvoice.core.api.audio.codec.AudioDecoder;
import com.enn3developer.gtnhvoice.core.api.audio.codec.CodecException;
import com.enn3developer.gtnhvoice.core.api.util.LogThrottle;
import com.enn3developer.gtnhvoice.core.audio.jitter.AdaptiveJitterBuffer;

/**
 * One remote speaker's full receive pipeline: its own Opus decoder (Opus is stateful - never shared across
 * sourceIds), its own {@link AdaptiveJitterBuffer}, and its own positioned AL source (owned by the shared
 * {@link PlaybackManager}, keyed by {@link #sourceId}).
 * <p>
 * Raw (undecoded) frames are offered into the jitter buffer keyed by sequence number as packets arrive, each tagged
 * with the routing the server stamped on its packet ({@link FrameRouting}: group id, positional flag, speaker
 * position); a dedicated poller thread drains it, sleeping via {@link AdaptiveJitterBuffer#awaitNextEvent} until
 * the exact moment the schedule has work (head frame due, or a concealable gap slot going overdue) rather than
 * polling on a fixed tick - emission is paced by the buffer's own 20ms due-time schedule, and an idle source's
 * poller sleeps indefinitely until the next packet arrives. Decoding happens in the order the buffer hands frames
 * back, so out-of-order UDP arrival doesn't feed the stateful decoder out of order. Isolated mid-stream packet
 * loss is masked with Opus packet loss concealment instead of stalling playback - see {@link #emitNextFrame()}
 * for the exact conditions.
 * <p>
 * Routing is applied at PLAYOUT, not arrival: as a frame leaves the buffer its positional flag and position go to
 * the AL source, and its group, resolved through the {@link GroupTable}, and its position go into the
 * {@link PlaybackFrame} context the playback filters see. A concealment frame reuses the context of the last real
 * frame emitted - the frame it continues - and re-applies nothing, since nothing new arrived.
 * <p>
 * Created lazily by {@link VoiceSourceManager} on the first {@code SourceAudioPacket} seen for a given sourceId,
 * which stays stable for the speaker's whole session. Two distinct lifecycle events, both driven by the manager:
 * {@link #segmentActive} on a short inactivity timeout (speaker paused, still connected - keeps this object but
 * clears its decode/jitter/AL state so the next segment starts clean) and {@link #destroy()} on
 * {@code SourceEndPacket} (speaker disconnected - tears everything down for good).
 */
final class VoiceSource {

    private static final int SAMPLE_RATE = 48_000;
    private static final int FRAME_SIZE = 960; // 20ms @ 48kHz mono
    private static final int JITTER_INITIAL_DELAY_FRAMES = 4;
    private static final long LOG_INTERVAL_MILLIS = 5_000L;
    private static final int MAX_CONSECUTIVE_PLC_FRAMES = 5;

    private final UUID sourceId;
    private final PlaybackManager playbackManager;
    private final DecoderFactory decoderFactory;
    private final GroupTable groupTable;
    private final LongSupplier clock;
    private final AdaptiveJitterBuffer<FrameRouting> jitterBuffer;
    private final AtomicBoolean destroyed = new AtomicBoolean();
    private final Object decoderLock = new Object();

    private AudioDecoder decoder;
    private volatile long lastPacketMillis;
    private volatile boolean segmentActive;
    private int distance;

    private final AtomicLong lastPollerFaultLogMillis = new AtomicLong();

    // Decode bookkeeping, accessed only under decoderLock (or directly by unit tests).
    private PlaybackFrame lastFrameContext;
    private long lastEmittedSequence = -1;
    private int consecutivePlcFrames;
    private boolean emittedSinceReset;
    private long framesEmitted;
    private long framesConcealed;
    private long lastDebugLogMillis;

    VoiceSource(@NotNull UUID sourceId, @NotNull PlaybackManager playbackManager, DecoderFactory decoderFactory,
        @NotNull GroupTable groupTable) {
        this(sourceId, playbackManager, decoderFactory, groupTable, System::currentTimeMillis);
    }

    /** @param clock drives the jitter schedule and packet timestamps */
    VoiceSource(@NotNull UUID sourceId, @NotNull PlaybackManager playbackManager, DecoderFactory decoderFactory,
        @NotNull GroupTable groupTable, @NotNull LongSupplier clock) {
        this.sourceId = sourceId;
        this.playbackManager = playbackManager;
        this.decoderFactory = decoderFactory;
        this.groupTable = groupTable;
        this.clock = clock;
        this.jitterBuffer = new AdaptiveJitterBuffer<>(clock, JITTER_INITIAL_DELAY_FRAMES);
    }

    void create(int distance) throws CodecException {
        open(distance);
    }

    void open(int distance) throws CodecException {
        this.distance = distance;
        decoder = decoderFactory.create(SAMPLE_RATE, false, FRAME_SIZE);

        playbackManager.createSource(
            sourceId,
            distance,
            PlayerVoiceSettings.getInstance()
                .getVolume(sourceId));

        lastPacketMillis = clock.getAsLong();
        segmentActive = true;
        GtnhVoice.LOG.debug("[VoiceSource] Created for sourceId={}", sourceId);
    }

    void handleAudio(long sequenceNumber, byte[] opusData, double x, double y, double z, boolean positional,
        short groupId) {
        lastPacketMillis = clock.getAsLong();
        if (!segmentActive) {
            segmentActive = true;
            GtnhVoice.LOG.debug("[VoiceSource] Segment resumed for sourceId={}", sourceId);
        }

        if (!playbackManager.isChannelLive(sourceId)) {
            playbackManager.createSource(
                sourceId,
                distance,
                PlayerVoiceSettings.getInstance()
                    .getVolume(sourceId));
        }
        jitterBuffer.offer(sequenceNumber, opusData, new FrameRouting(groupId, positional, x, y, z));
    }

    boolean isSegmentActive() {
        return segmentActive;
    }

    void destroy() {
        if (!destroyed.compareAndSet(false, true)) return;

        synchronized (decoderLock) {
            if (decoder != null) {
                decoder.close();
            }
        }
        playbackManager.destroySource(sourceId);
        GtnhVoice.LOG.debug("[VoiceSource] Destroyed for sourceId={}", sourceId);
    }

    /**
     * Driven by {@link VoiceSourceManager}'s shared decode thread: checks inactivity, drains all currently-due
     * frames from this source's jitter buffer, and returns the next wall-clock timestamp (ms) when this source
     * will next need attention (or {@link Long#MAX_VALUE} if completely idle).
     */
    long drainAndNextDeadline(long now, long inactivityTimeoutMillis) {
        synchronized (decoderLock) {
            if (destroyed.get()) return Long.MAX_VALUE;

            if (segmentActive && now - lastPacketMillis > inactivityTimeoutMillis) {
                segmentActive = false;
                jitterBuffer.clear();
                playbackManager.resetSource(sourceId);
                decoder.reset();
                consecutivePlcFrames = 0;
                emittedSinceReset = false;
                lastEmittedSequence = -1;
                GtnhVoice.LOG.debug(
                    "[VoiceSource] Inactivity reset for sourceId={} (idle {}ms)",
                    sourceId,
                    now - lastPacketMillis);
                return Long.MAX_VALUE;
            }

            while (!destroyed.get()) {
                boolean emitted;
                try {
                    emitted = emitNextFrame();
                } catch (RuntimeException | AssertionError e) {
                    emitted = true;
                    if (LogThrottle.shouldLog(lastPollerFaultLogMillis, LOG_INTERVAL_MILLIS)) {
                        GtnhVoice.LOG.error(
                            "[VoiceSource] Dropped frame after unexpected poller fault for sourceId={}",
                            sourceId,
                            e);
                    }
                }
                if (!emitted) break;
            }

            if (GtnhVoice.LOG.isDebugEnabled() && now - lastDebugLogMillis >= LOG_INTERVAL_MILLIS) {
                GtnhVoice.LOG.debug(
                    "[JitterBuffer] sourceId={} buffered={} targetDelayMs={} framesEmitted={} framesConcealed={}",
                    sourceId,
                    jitterBuffer.size(),
                    jitterBuffer.currentTargetDelayMillis(),
                    framesEmitted,
                    framesConcealed);
                lastDebugLogMillis = now;
            }

            long nextDeadline = jitterBuffer.nextEventDeadlineMillis(concealDeadlineSequence());
            if (segmentActive) {
                long inactivityDeadline = lastPacketMillis + inactivityTimeoutMillis + 1L;
                if (inactivityDeadline < nextDeadline) nextDeadline = inactivityDeadline;
            }
            return nextDeadline;
        }
    }

    /**
     * The slot whose overdue time should also wake the poller (a concealable gap), or -1 while packet-loss
     * concealment isn't currently eligible. Mirrors the consumer-side conditions of
     * {@link #shouldConcealGap(long)}; the buffer-side ones (a later frame actually buffered) are evaluated by
     * {@link AdaptiveJitterBuffer#awaitNextEvent} itself.
     */
    private long concealDeadlineSequence() {
        if (!emittedSinceReset) return -1;
        if (consecutivePlcFrames >= MAX_CONSECUTIVE_PLC_FRAMES) return -1;

        return lastEmittedSequence + 1;
    }

    /**
     * Emits at most one 20ms frame into playback: the next in-order frame if it's due, else a
     * packet-loss-concealment frame for a genuinely missing slot. Returns whether anything was consumed, so
     * the caller drains all currently-due work before blocking again. Concealment only fires for isolated
     * mid-stream loss - the missing slot's playback time has passed, a later frame is already buffered (proof
     * the stream is still flowing, so this isn't the sender pausing), and that later frame isn't itself due yet
     * (if it is, the whole gap is stale and we skip ahead rather than replaying the outage late and dragging
     * extra latency behind us for the rest of the segment). Package-private as the poller's single step, so tests
     * can drive emission by hand (see {@link #open}).
     */
    boolean emitNextFrame() {
        // Frames at or below the last emitted sequence arrived too late - their slot was already played or
        // concealed, and decoding them now would feed the stateful decoder out of order.
        jitterBuffer.discardThrough(lastEmittedSequence);

        Long headSequence = jitterBuffer.peekSequenceNumber();
        if (headSequence == null) return false; // nothing buffered: sender pause or stream end - never concealed

        if (headSequence > lastEmittedSequence + 1 && shouldConcealGap(headSequence)) {
            emitConcealment();
            return true;
        }

        AdaptiveJitterBuffer.Frame<FrameRouting> frame = jitterBuffer.poll();
        if (frame == null) return false; // head frame isn't due yet (pre-buffering phase)

        lastEmittedSequence = frame.sequenceNumber;
        consecutivePlcFrames = 0;
        lastFrameContext = applyRouting(frame.tag);
        try {
            short[] decoded = decoder.decode(frame.data);
            playbackManager.submit(lastFrameContext, decoded);
            framesEmitted++;
            emittedSinceReset = true;
        } catch (CodecException e) {
            GtnhVoice.LOG.error("[VoiceSource] Failed to decode frame for sourceId={}", sourceId, e);
        }
        return true; // the frame was consumed from the buffer either way - that's progress
    }

    private boolean shouldConcealGap(long headSequence) {
        if (!emittedSinceReset) return false; // never synthesize ahead of a segment's first real frame
        if (consecutivePlcFrames >= MAX_CONSECUTIVE_PLC_FRAMES) return false;
        if (!jitterBuffer.isSequenceOverdue(lastEmittedSequence + 1)) return false;

        // If the buffered head is itself already due, the entire gap is stale (e.g. a burst outage) - skip
        // ahead to real audio instead of stacking concealment frames in front of it.
        return !jitterBuffer.isSequenceOverdue(headSequence);
    }

    private void emitConcealment() {
        // The slot is consumed either way, so a late arrival for it gets discarded rather than decoded out of
        // order after the concealment frame already advanced the decoder state.
        lastEmittedSequence++;
        consecutivePlcFrames++;

        try {
            short[] concealed = decoder.decode(null); // null input = Opus packet loss concealment
            playbackManager.submit(lastFrameContext, concealed);
            framesConcealed++;
        } catch (CodecException e) {
            GtnhVoice.LOG.error("[VoiceSource] Failed to conceal lost frame for sourceId={}", sourceId, e);
        }
    }

    /**
     * Hands a real frame's routing to playback as it plays out: positional flag and position to the AL source
     * (per frame, not per source - the server-side group decides positional-vs-flat frame by frame, so a speaker
     * switching groups mid-stream flips the existing AL source's mode without teardown; the position is recorded
     * even for flat frames so a flip back to positional resumes from a fresh location), and the group resolved
     * into the frame context every playback filter sees, with the position the frame plays from.
     */
    private PlaybackFrame applyRouting(FrameRouting routing) {
        playbackManager.setPositional(sourceId, routing.positional());
        playbackManager.updateSourcePosition(sourceId, routing.x(), routing.y(), routing.z());
        return PlaybackFrame.of(
            sourceId,
            groupTable.resolve(routing.groupId()),
            routing.positional(),
            routing.x(),
            routing.y(),
            routing.z());
    }

    /** The routing the server stamped on one audio packet, carried through the jitter buffer with its frame. */
    private record FrameRouting(short groupId, boolean positional, double x, double y, double z) {}
}
