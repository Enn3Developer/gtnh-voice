package com.enn3developer.gtnhvoice.server;

import java.net.InetSocketAddress;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import com.enn3developer.gtnhvoice.GtnhVoice;
import com.enn3developer.gtnhvoice.api.server.IVoiceSession;
import com.enn3developer.gtnhvoice.core.api.util.LogThrottle;
import com.enn3developer.gtnhvoice.core.encryption.aes.AesEncryption;
import com.enn3developer.gtnhvoice.network.VoiceProtocol;

/**
 * Server-side voice session state for one player: identity, AES-GCM encryption,
 * dynamically re-learned UDP endpoint, and 64-slot audio anti-replay window.
 */
public final class VoiceServerSession implements IVoiceSession {

    private static final long RELEARN_LOG_THROTTLE_MILLIS = 5000;
    private static final int AUDIO_REPLAY_WINDOW = 64;

    private final UUID playerUuid;
    private final String playerName;
    private final UUID sessionId;
    private final AesEncryption encryption;
    private final byte[] serverPublicKey;
    private final byte[] clientPublicKey;
    private final Object owner;

    private volatile InetSocketAddress lastAddress;
    private volatile long lastSeenMillis;
    private volatile long lastAcceptedTimestamp;
    private final AtomicLong lastRelearnLogMillis = new AtomicLong();

    private boolean audioReplaySeen;
    private long audioReplayHighestSeq;
    private long audioReplayBitmap;

    public VoiceServerSession(@NotNull UUID playerUuid, @NotNull String playerName, @NotNull UUID sessionId,
        @NotNull AesEncryption encryption) {
        this(playerUuid, playerName, sessionId, encryption, new byte[0], new byte[0], null);
    }

    public VoiceServerSession(@NotNull UUID playerUuid, @NotNull String playerName, @NotNull UUID sessionId,
        @NotNull AesEncryption encryption, @NotNull byte[] serverPublicKey, @NotNull byte[] clientPublicKey,
        Object owner) {
        this.playerUuid = playerUuid;
        this.playerName = playerName;
        this.sessionId = sessionId;
        this.encryption = encryption;
        this.serverPublicKey = serverPublicKey;
        this.clientPublicKey = clientPublicKey;
        this.owner = owner;
        this.lastSeenMillis = System.currentTimeMillis();
    }

    @Override
    public @NotNull UUID getPlayerUuid() {
        return playerUuid;
    }

    @Override
    public @NotNull String getPlayerName() {
        return playerName;
    }

    @Override
    public boolean hasUdpAddress() {
        return lastAddress != null;
    }

    public UUID getSessionId() {
        return sessionId;
    }

    public Object getOwner() {
        return owner;
    }

    public byte[] getServerPublicKey() {
        return serverPublicKey;
    }

    public byte[] getClientPublicKey() {
        return clientPublicKey;
    }

    public AesEncryption getEncryption() {
        return encryption;
    }

    public @Nullable InetSocketAddress getLastAddress() {
        return lastAddress;
    }

    public long getLastSeenMillis() {
        return lastSeenMillis;
    }

    /** Test helper: updates last-seen and relearns address without advancing the anti-replay watermark. */
    public void touch(@NotNull InetSocketAddress address) {
        lastSeenMillis = System.currentTimeMillis();
        relearnAddress(address);
    }

    /** Updates last-seen and relearns the UDP address if {@code packetTimestamp} is strictly newer. */
    public void touch(@NotNull InetSocketAddress address, long packetTimestamp) {
        lastSeenMillis = System.currentTimeMillis();
        if (packetTimestamp <= lastAcceptedTimestamp) return;
        lastAcceptedTimestamp = packetTimestamp;
        relearnAddress(address);
    }

    /** Sliding 64-slot anti-replay filter over authenticated audio sequence numbers. */
    public synchronized boolean acceptAudioSequence(long sequenceNumber) {
        if (!audioReplaySeen) {
            audioReplaySeen = true;
            audioReplayHighestSeq = sequenceNumber;
            audioReplayBitmap = 1L;
            return true;
        }

        if (sequenceNumber > audioReplayHighestSeq) {
            long shift = sequenceNumber - audioReplayHighestSeq;
            audioReplayBitmap = shift >= AUDIO_REPLAY_WINDOW ? 1L : (audioReplayBitmap << shift) | 1L;
            audioReplayHighestSeq = sequenceNumber;
            return true;
        }

        long diff = audioReplayHighestSeq - sequenceNumber;
        if (diff >= AUDIO_REPLAY_WINDOW) return false;

        long mask = 1L << diff;
        if ((audioReplayBitmap & mask) != 0L) return false;

        audioReplayBitmap |= mask;
        return true;
    }

    private void relearnAddress(@NotNull InetSocketAddress address) {
        InetSocketAddress previous = lastAddress;
        if (previous == null) {
            lastAddress = address;
            if (LogThrottle.shouldLog(lastRelearnLogMillis, RELEARN_LOG_THROTTLE_MILLIS)) {
                GtnhVoice.LOG.info(
                    "Voice session established: {} <-> {} <-> {}",
                    playerName,
                    VoiceProtocol.abbreviateSessionId(sessionId),
                    address);
            }
        } else if (!previous.equals(address)) {
            lastAddress = address;
            if (LogThrottle.shouldLog(lastRelearnLogMillis, RELEARN_LOG_THROTTLE_MILLIS)) {
                GtnhVoice.LOG.debug(
                    "Voice session re-learned address: {} <-> {} <-> {} (was {})",
                    playerName,
                    VoiceProtocol.abbreviateSessionId(sessionId),
                    address,
                    previous);
            }
        }
    }
}
