package com.enn3developer.gtnhvoice.client.source;

import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

import org.jetbrains.annotations.NotNull;

import com.enn3developer.gtnhvoice.Config;
import com.enn3developer.gtnhvoice.GtnhVoice;
import com.enn3developer.gtnhvoice.client.playback.PlaybackManager;
import com.enn3developer.gtnhvoice.core.api.audio.codec.CodecException;
import com.enn3developer.gtnhvoice.core.audio.codec.opus.OpusCodecSupplier;
import com.enn3developer.gtnhvoice.core.proto.packets.udp.clientbound.SourceAudioPacket;
import com.enn3developer.gtnhvoice.core.proto.packets.udp.clientbound.SourceEndPacket;

/**
 * Owns every {@link VoiceSource} for one voice session, the single shared {@link PlaybackManager}, and a single
 * shared decode/inactivity thread ({@code gtnhvoice-decoder}) that drives all active speakers' jitter buffers.
 */
public final class VoiceSourceManager {

    private static final long INACTIVITY_TIMEOUT_MILLIS = 250L;
    private static final int MAX_SOURCES = 64;

    private final Map<UUID, VoiceSource> sources = new ConcurrentHashMap<>();
    private final Map<UUID, Short> lastGroupIdBySource = new ConcurrentHashMap<>();
    private final PlaybackManager playbackManager;
    private final DecoderFactory decoderFactory;
    private final Function<UUID, Optional<String>> rosterLookup;
    private final GroupTable groupTable;

    private final Object wakeLock = new Object();
    private boolean wakeRequested;
    private Thread decodeThread;
    private volatile boolean running;

    public VoiceSourceManager(Function<UUID, Optional<String>> rosterLookup, GroupTable groupTable) {
        this(new PlaybackManager(), OpusCodecSupplier::createDecoder, rosterLookup, groupTable);
    }

    VoiceSourceManager(PlaybackManager playbackManager, DecoderFactory decoderFactory,
        Function<UUID, Optional<String>> rosterLookup, GroupTable groupTable) {
        this.playbackManager = playbackManager;
        this.decoderFactory = decoderFactory;
        this.rosterLookup = rosterLookup;
        this.groupTable = groupTable;
    }

    public void start() {
        if (running) return;
        running = true;

        playbackManager.start(Config.getOutputDeviceOrNull(), Config.getHrtfMode());

        decodeThread = new Thread(this::runDecodeLoop, "gtnhvoice-decoder");
        decodeThread.setDaemon(true);
        decodeThread.start();

        GtnhVoice.LOG.info("[VoiceSource] Manager started");
    }

    public void stop() {
        if (!running) return;
        running = false;

        wakeDecoder();
        if (decodeThread != null) {
            decodeThread.interrupt();
            try {
                decodeThread.join(2000);
            } catch (InterruptedException e) {
                Thread.currentThread()
                    .interrupt();
            }
            decodeThread = null;
        }

        for (VoiceSource source : sources.values()) {
            source.destroy();
        }
        sources.clear();
        lastGroupIdBySource.clear();

        playbackManager.stop();
        GtnhVoice.LOG.info("[VoiceSource] Manager stopped");
    }

    public void onSourceAudio(@NotNull SourceAudioPacket packet, int distance) {
        if (!running) return;

        UUID sourceId = packet.getSourceId();
        if (!sources.containsKey(sourceId)) {
            if (!rosterLookup.apply(sourceId)
                .isPresent()) return;
            if (sources.size() >= MAX_SOURCES) return;
        }

        VoiceSource source = sources.computeIfAbsent(sourceId, uuid -> running ? createSource(uuid, distance) : null);
        if (source == null) return;

        lastGroupIdBySource.put(sourceId, packet.getGroupId());
        source.handleAudio(
            packet.getSequenceNumber(),
            packet.getData(),
            packet.getX(),
            packet.getY(),
            packet.getZ(),
            packet.isPositional(),
            packet.getGroupId());
        wakeDecoder();
    }

    public short lastGroupIdFor(@NotNull UUID sourceId) {
        Short groupId = lastGroupIdBySource.get(sourceId);
        return groupId == null ? 0 : groupId;
    }

    public void removeSource(UUID sourceId) {
        lastGroupIdBySource.remove(sourceId);
        VoiceSource source = sources.remove(sourceId);
        if (source != null) source.destroy();
    }

    public void onSourceEnd(@NotNull SourceEndPacket packet) {
        removeSource(packet.getSourceId());
    }

    public void updateListener(double x, double y, double z, float lookX, float lookY, float lookZ) {
        playbackManager.updateListener(x, y, z, lookX, lookY, lookZ);
    }

    public PlaybackManager getPlaybackManager() {
        return playbackManager;
    }

    public Set<UUID> getSpeakingSourceIds() {
        Set<UUID> speaking = new HashSet<>();
        collectSpeakingSourceIds(speaking);
        return speaking;
    }

    /** Populates {@code out} with active speaking sourceIds without allocating a fresh set. */
    public void collectSpeakingSourceIds(@NotNull Set<UUID> out) {
        out.clear();
        for (Map.Entry<UUID, VoiceSource> entry : sources.entrySet()) {
            if (entry.getValue()
                .isSegmentActive()) {
                out.add(entry.getKey());
            }
        }
    }

    private VoiceSource createSource(UUID sourceId, int distance) {
        VoiceSource source = new VoiceSource(sourceId, playbackManager, decoderFactory, groupTable);
        try {
            source.create(distance);
        } catch (CodecException e) {
            GtnhVoice.LOG.error("[VoiceSource] Failed to open decoder for sourceId={}", sourceId, e);
            return null;
        }

        GtnhVoice.LOG.debug(
            "[VoiceSource] New source sourceId={} resolved via roster to name={}",
            sourceId,
            rosterLookup.apply(sourceId)
                .orElse("<unknown>"));

        return source;
    }

    private void wakeDecoder() {
        synchronized (wakeLock) {
            wakeRequested = true;
            wakeLock.notifyAll();
        }
    }

    private void runDecodeLoop() {
        while (running) {
            long now = System.currentTimeMillis();
            long earliestDeadline = Long.MAX_VALUE;
            for (VoiceSource source : sources.values()) {
                long deadline = source.drainAndNextDeadline(now, INACTIVITY_TIMEOUT_MILLIS);
                if (deadline < earliestDeadline) earliestDeadline = deadline;
            }

            synchronized (wakeLock) {
                if (!running) break;
                if (wakeRequested) {
                    wakeRequested = false;
                    continue;
                }
                try {
                    if (earliestDeadline == Long.MAX_VALUE) {
                        wakeLock.wait();
                    } else {
                        long waitMs = earliestDeadline - System.currentTimeMillis();
                        if (waitMs > 0) wakeLock.wait(waitMs);
                    }
                } catch (InterruptedException e) {
                    break;
                }
                wakeRequested = false;
            }
        }
    }
}
