package com.enn3developer.gtnhvoice.client;

import java.net.InetSocketAddress;
import java.security.KeyPair;
import java.security.PublicKey;
import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import com.enn3developer.gtnhvoice.Config;
import com.enn3developer.gtnhvoice.GtnhVoice;
import com.enn3developer.gtnhvoice.Tags;
import com.enn3developer.gtnhvoice.api.client.ICapturePcmFilter;
import com.enn3developer.gtnhvoice.client.capture.CaptureManager;
import com.enn3developer.gtnhvoice.client.playback.PlaybackFrame;
import com.enn3developer.gtnhvoice.client.playback.PlaybackManager;
import com.enn3developer.gtnhvoice.client.source.GroupDisplayName;
import com.enn3developer.gtnhvoice.client.source.GroupTable;
import com.enn3developer.gtnhvoice.client.source.VoiceSourceManager;
import com.enn3developer.gtnhvoice.core.api.audio.codec.AudioEncoder;
import com.enn3developer.gtnhvoice.core.api.audio.codec.CodecException;
import com.enn3developer.gtnhvoice.core.api.util.LogThrottle;
import com.enn3developer.gtnhvoice.core.audio.codec.opus.OpusCodecSupplier;
import com.enn3developer.gtnhvoice.core.audio.filter.rnnoise.NoiseSuppressionFilter;
import com.enn3developer.gtnhvoice.core.audio.filter.rnnoise.NoiseSuppressionFilterSupplier;
import com.enn3developer.gtnhvoice.core.encryption.aes.AesEncryption;
import com.enn3developer.gtnhvoice.core.proto.data.audio.codec.opus.OpusMode;
import com.enn3developer.gtnhvoice.core.proto.packets.Packet;
import com.enn3developer.gtnhvoice.core.proto.packets.udp.PacketUdp;
import com.enn3developer.gtnhvoice.core.proto.packets.udp.bothbound.PingPacket;
import com.enn3developer.gtnhvoice.core.proto.packets.udp.clientbound.SourceAudioPacket;
import com.enn3developer.gtnhvoice.core.proto.packets.udp.clientbound.SourceEndPacket;
import com.enn3developer.gtnhvoice.core.transport.UdpTransportClient;
import com.enn3developer.gtnhvoice.network.ClientHelloPacket;
import com.enn3developer.gtnhvoice.network.GroupNames;
import com.enn3developer.gtnhvoice.network.NetworkHandler;
import com.enn3developer.gtnhvoice.network.ServerHelloPacket;
import com.enn3developer.gtnhvoice.network.ServerRejectPacket;
import com.enn3developer.gtnhvoice.network.VoiceGroupTablePacket;
import com.enn3developer.gtnhvoice.network.VoiceGroupUpdatePacket;
import com.enn3developer.gtnhvoice.network.VoiceProtocol;
import com.enn3developer.gtnhvoice.network.VoiceRosterSnapshotPacket;
import com.enn3developer.gtnhvoice.network.VoiceRosterUpdatePacket;

/**
 * Client-side voice session manager: drives the X25519 handshake, owns the UDP transport,
 * capture-send worker, receive-side {@link VoiceSourceManager}, roster, and group table.
 */
public final class VoiceClientManager {

    private static final VoiceClientManager INSTANCE = new VoiceClientManager();

    private static final long PING_INTERVAL_MILLIS = 5000L;
    private static final long PING_LOG_THROTTLE_MILLIS = 30_000L;
    private static final long LOG_THROTTLE_MILLIS = 5000L;
    private static final int OPUS_MTU_SIZE = 1275;
    private static final long WORKER_JOIN_TIMEOUT_MILLIS = 1000L;
    private static final long HANDSHAKE_RETRY_INTERVAL_MILLIS = 1000L;
    private static final int HANDSHAKE_MAX_ATTEMPTS = 10;
    private static final long MIC_LEVEL_STALE_MS = 250L;

    private static final PingPacket PING_PACKET = new PingPacket();
    private static final GroupDisplayName DEFAULT_GROUP_DISPLAY_NAME = GroupDisplayName.of("local", null);
    private static final PlaybackFrame MIC_MONITOR_FRAME = PlaybackFrame
        .of(PlaybackManager.MIC_MONITOR_SOURCE_ID, GroupTable.LOCAL, false, Double.NaN, Double.NaN, Double.NaN);

    private volatile VoiceClientSession session = VoiceClientSession.DISCONNECTED;
    private volatile String pendingHost;
    private volatile KeyPair handshakeKeyPair;
    private volatile byte[] handshakePublicKey;

    private UdpTransportClient udpClient;
    private ScheduledExecutorService pingExecutor;
    private ScheduledExecutorService handshakeExecutor;
    private final AtomicLong lastPingLogMillis = new AtomicLong();
    private final AtomicLong lastUnknownSessionLogMillis = new AtomicLong();
    private final AtomicLong lastReadFailureLogMillis = new AtomicLong();

    private volatile CaptureManager captureManager;
    private volatile ActivationGate activationGate;
    private AudioEncoder captureEncoder;
    private NoiseSuppressionFilter noiseSuppressionFilter;
    private CaptureSendWorker captureSendWorker;

    private volatile boolean micMonitorActive;
    private volatile float micLevel;
    private volatile long micLevelAtMillis;
    private volatile VoiceSourceManager voiceSourceManager;
    private volatile Runnable captureSessionResetHook;

    private final CapturePcmFilterChain capturePcmFilterChain = new CapturePcmFilterChain();
    private final VoiceSessionListeners sessionListeners = new VoiceSessionListeners();
    private final Map<UUID, String> roster = new ConcurrentHashMap<>();
    private final Map<UUID, String> rosterView = Collections.unmodifiableMap(roster);
    private volatile GroupDisplayName groupDisplayName = DEFAULT_GROUP_DISPLAY_NAME;
    private final GroupTable groupTable = new GroupTable();

    public static VoiceClientManager getInstance() {
        return INSTANCE;
    }

    VoiceClientManager() {}

    public VoiceClientSession getSession() {
        return session;
    }

    public void bindCaptureManager(@NotNull CaptureManager captureManager) {
        this.captureManager = captureManager;
    }

    public void bindActivationGate(@NotNull ActivationGate activationGate) {
        this.activationGate = activationGate;
    }

    public boolean isSpeaking() {
        if (isMuted()) return false;
        ActivationGate gate = activationGate;
        return gate != null && gate.isSpeaking();
    }

    public boolean isTransmittingAs(@NotNull UUID activationId) {
        ActivationGate gate = activationGate;
        return gate != null && gate.isTransmittingAs(activationId);
    }

    public boolean isMuted() {
        CaptureManager manager = captureManager;
        return manager != null && manager.isMuted();
    }

    public @Nullable VoiceSourceManager getVoiceSourceManager() {
        return voiceSourceManager;
    }

    public boolean isSessionActive() {
        return voiceSourceManager != null;
    }

    public void applyOutputVolume() {
        VoiceSourceManager sourceManager = voiceSourceManager;
        if (sourceManager == null) return;
        sourceManager.getPlaybackManager()
            .setMasterVolume(Config.outputVolume / 100f);
    }

    public void setMicMonitorActive(boolean active) {
        micMonitorActive = active;
        VoiceSourceManager sourceManager = voiceSourceManager;
        if (sourceManager == null) return;
        applyMicMonitor(sourceManager.getPlaybackManager(), active);
    }

    private static void applyMicMonitor(PlaybackManager playback, boolean active) {
        if (active) {
            playback.createSource(PlaybackManager.MIC_MONITOR_SOURCE_ID, 0, 1f);
            playback.setPositional(PlaybackManager.MIC_MONITOR_SOURCE_ID, false);
            playback.setMicMonitorMuting(true);
        } else {
            playback.setMicMonitorMuting(false);
            playback.destroySource(PlaybackManager.MIC_MONITOR_SOURCE_ID);
        }
    }

    private void publishMicLevel(double levelDb) {
        float normalized = (float) ((levelDb + 60.0) / 60.0);
        micLevel = Math.max(0f, Math.min(1f, normalized));
        micLevelAtMillis = System.currentTimeMillis();
    }

    public float getMicLevel() {
        return System.currentTimeMillis() - micLevelAtMillis > MIC_LEVEL_STALE_MS ? 0f : micLevel;
    }

    private void submitMicMonitorFrame(short[] frame) {
        VoiceSourceManager sourceManager = voiceSourceManager;
        if (sourceManager == null) return;
        sourceManager.getPlaybackManager()
            .submit(MIC_MONITOR_FRAME, frame);
    }

    CapturePcmFilterChain capturePcmFilterChainView() {
        return capturePcmFilterChain;
    }

    VoiceSessionListeners sessionListenersView() {
        return sessionListeners;
    }

    public Object attachAddonCaptureFilter(String addonName, ICapturePcmFilter filter) {
        Objects.requireNonNull(addonName, "addonName");
        Objects.requireNonNull(filter, "filter");

        AddonCaptureFilterAdapter adapter = new AddonCaptureFilterAdapter(addonName, filter);
        capturePcmFilterChain.add(adapter);
        return adapter;
    }

    public void detachAddonCaptureFilter(Object handle) {
        capturePcmFilterChain.remove((AddonCaptureFilterAdapter) Objects.requireNonNull(handle, "handle"));
    }

    public void attachAddonSessionBridge(Runnable onSessionStarted, Runnable onSessionStopping) {
        Objects.requireNonNull(onSessionStarted, "onSessionStarted");
        Objects.requireNonNull(onSessionStopping, "onSessionStopping");

        sessionListeners.add(new VoiceSessionListener() {

            @Override
            public void sessionStarted() {
                onSessionStarted.run();
            }

            @Override
            public void sessionStopping() {
                onSessionStopping.run();
            }
        });
    }

    public void attachCaptureSessionResetHook(Runnable hook) {
        captureSessionResetHook = Objects.requireNonNull(hook, "hook");
    }

    public synchronized void onConnectedToServer(@NotNull String host) {
        closeUdp();
        pendingHost = host;

        handshakeKeyPair = VoiceProtocol.generateEphemeralKeyPair();
        handshakePublicKey = VoiceProtocol.encodePublicKey(handshakeKeyPair.getPublic());
        session = VoiceClientSession.CONNECTING;

        startHandshakeRetry(host);
    }

    public synchronized void onDisconnected() {
        closeUdp();
        session = VoiceClientSession.DISCONNECTED;
        pendingHost = null;
        discardHandshakeKeypair();
        roster.clear();
        groupDisplayName = DEFAULT_GROUP_DISPLAY_NAME;
        groupTable.clear();
        HeadIconCache.getInstance()
            .clearAll();
    }

    public Optional<String> resolveName(@NotNull UUID sourceId) {
        return Optional.ofNullable(roster.get(sourceId));
    }

    public Map<UUID, String> getRosterView() {
        return rosterView;
    }

    public synchronized void handleRosterSnapshot(@NotNull VoiceRosterSnapshotPacket packet) {
        roster.clear();
        roster.putAll(packet.getRoster());
        GtnhVoice.LOG.debug("Client voice roster snapshot applied ({} players)", roster.size());
    }

    public synchronized void handleRosterUpdate(@NotNull VoiceRosterUpdatePacket packet) {
        if (packet.getMode() == VoiceRosterUpdatePacket.MODE_ADD) {
            roster.put(packet.getPlayerUuid(), packet.getPlayerName());
        } else {
            roster.remove(packet.getPlayerUuid());
            HeadIconCache.getInstance()
                .evict(packet.getPlayerUuid());
            VoiceSourceManager mgr = voiceSourceManager;
            if (mgr != null) mgr.removeSource(packet.getPlayerUuid());
        }
        GtnhVoice.LOG.debug(
            "Client voice roster updated ({} {})",
            packet.getMode() == VoiceRosterUpdatePacket.MODE_ADD ? "ADD" : "REMOVE",
            packet.getPlayerName());
    }

    public String getGroupDisplayName() {
        return groupDisplayName.text();
    }

    public synchronized void handleGroupUpdate(@NotNull VoiceGroupUpdatePacket packet) {
        groupDisplayName = GroupDisplayName.of(packet.getGroupDisplayName(), packet.getGroupDisplayComponentJson());
        GtnhVoice.LOG.debug("Client voice group display name set to '{}'", groupDisplayName);
    }

    public synchronized void handleGroupTable(@NotNull VoiceGroupTablePacket packet) {
        groupTable.replace(packet.getGroupTable());
        GtnhVoice.LOG.debug("Client voice group table applied: {}", groupTable);
    }

    public String groupDisplayNameFor(@NotNull UUID sourceId) {
        VoiceSourceManager sourceManager = voiceSourceManager;
        if (sourceManager == null) return "";
        GroupNames names = groupTable.lookup(sourceManager.lastGroupIdFor(sourceId));
        return names == null ? "" : names.displayName();
    }

    public synchronized void handleServerHello(@NotNull ServerHelloPacket packet) {
        UUID sessionId = packet.getSessionId();

        VoiceClientSession currentSession = session;
        if (currentSession.getState() == VoiceClientSession.State.CONNECTED
            && sessionId.equals(currentSession.getSessionId())) {
            GtnhVoice.LOG.debug(
                "Ignored duplicate ServerHello for connected session {}",
                VoiceProtocol.abbreviateSessionId(sessionId));
            return;
        }

        KeyPair keyPair = handshakeKeyPair;
        if (keyPair == null) {
            GtnhVoice.LOG.warn("Received ServerHello with no local handshake keypair; ignoring");
            return;
        }
        byte[] key;
        try {
            PublicKey serverPublic = VoiceProtocol.decodePublicKey(packet.getPublicKey());
            byte[] sharedSecret = VoiceProtocol.computeSharedSecret(keyPair.getPrivate(), serverPublic);
            key = VoiceProtocol.deriveKey(sharedSecret);
        } catch (Exception e) {
            closeUdp();
            discardHandshakeKeypair();
            session = VoiceClientSession.disabled("voice key exchange failed: " + e.getMessage());
            GtnhVoice.LOG.error("Voice key exchange failed", e);
            return;
        }
        AesEncryption encryption = new AesEncryption(key);

        String host = packet.getUdpHost()
            .isEmpty() ? pendingHost : packet.getUdpHost();

        try {
            closeUdp();

            udpClient = new UdpTransportClient(this::onUdpPacket);
            udpClient.connect(host, packet.getUdpPort());

            session = new VoiceClientSession(
                VoiceClientSession.State.CONNECTED,
                null,
                sessionId,
                encryption,
                packet.getDistance(),
                packet.getOpusMode(),
                packet.getFrameSize(),
                packet.getSampleRate());

            voiceSourceManager = new VoiceSourceManager(this::resolveName, groupTable);
            voiceSourceManager.start();
            if (micMonitorActive) {
                applyMicMonitor(voiceSourceManager.getPlaybackManager(), true);
            }

            startPinging(sessionId, encryption);

            CaptureManager manager = captureManager;
            if (manager != null) {
                manager.start();
            }
            startCaptureSending(sessionId, encryption, packet.getOpusMode(), packet.getSampleRate());

            sessionListeners.fireSessionStarted();

            GtnhVoice.LOG.info(
                "Voice connected: sessionId={} keyFingerprint={} udp={}:{} distance={} opusMode={} frameSize={} sampleRate={}",
                VoiceProtocol.abbreviateSessionId(sessionId),
                VoiceProtocol.fingerprintKey(key),
                host,
                packet.getUdpPort(),
                packet.getDistance(),
                packet.getOpusMode(),
                packet.getFrameSize(),
                packet.getSampleRate());
        } catch (Exception e) {
            closeUdp();
            discardHandshakeKeypair();
            session = VoiceClientSession.disabled("failed to open UDP: " + e.getMessage());
            GtnhVoice.LOG.error("Failed to open voice UDP socket to {}:{}", host, packet.getUdpPort(), e);
        }
    }

    public synchronized void handleServerReject(@NotNull ServerRejectPacket packet) {
        closeUdp();
        discardHandshakeKeypair();

        String reason = "incompatible (server protocol " + packet.getServerProtocolVersion()
            + ", reason code "
            + packet.getReason()
            + ")";
        session = VoiceClientSession.disabled(reason);
        GtnhVoice.LOG.warn("Voice disabled: {}", reason);
    }

    private void startHandshakeRetry(String host) {
        AtomicInteger attempts = new AtomicInteger();

        handshakeExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread thread = new Thread(r, "gtnhvoice-handshake");
            thread.setDaemon(true);
            return thread;
        });
        handshakeExecutor.scheduleAtFixedRate(
            () -> sendClientHello(host, attempts),
            0,
            HANDSHAKE_RETRY_INTERVAL_MILLIS,
            TimeUnit.MILLISECONDS);
    }

    private synchronized void sendClientHello(String host, AtomicInteger attempts) {
        if (session.getState() != VoiceClientSession.State.CONNECTING) {
            stopHandshakeRetry();
            return;
        }

        int attempt = attempts.incrementAndGet();
        if (attempt > HANDSHAKE_MAX_ATTEMPTS) {
            stopHandshakeRetry();
            discardHandshakeKeypair();
            session = VoiceClientSession.disabled(
                "voice handshake timed out after " + HANDSHAKE_MAX_ATTEMPTS + " attempts (no ServerHello/ServerReject)");
            GtnhVoice.LOG.warn("Voice handshake to {} timed out after {} attempts", host, HANDSHAKE_MAX_ATTEMPTS);
            return;
        }

        byte claimedVersion = Config.debugForceProtocolMismatch ? (byte) (VoiceProtocol.PROTOCOL_VERSION + 1)
            : VoiceProtocol.PROTOCOL_VERSION;
        NetworkHandler.WRAPPER.sendToServer(new ClientHelloPacket(claimedVersion, Tags.VERSION, handshakePublicKey));

        GtnhVoice.LOG.debug(
            "Sent ClientHello to {} (attempt {}/{}, protocolVersion={}, modVersion={})",
            host,
            attempt,
            HANDSHAKE_MAX_ATTEMPTS,
            claimedVersion,
            Tags.VERSION);
    }

    private void stopHandshakeRetry() {
        if (handshakeExecutor != null) {
            handshakeExecutor.shutdownNow();
            handshakeExecutor = null;
        }
    }

    private void discardHandshakeKeypair() {
        handshakeKeyPair = null;
        handshakePublicKey = null;
    }

    private void startPinging(UUID sessionId, AesEncryption encryption) {
        pingExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread thread = new Thread(r, "gtnhvoice-ping");
            thread.setDaemon(true);
            return thread;
        });
        pingExecutor
            .scheduleAtFixedRate(() -> sendPing(sessionId, encryption), 0, PING_INTERVAL_MILLIS, TimeUnit.MILLISECONDS);
    }

    private void sendPing(UUID sessionId, AesEncryption encryption) {
        UdpTransportClient client = udpClient;
        if (client == null) return;

        try {
            client.send(PING_PACKET, sessionId, encryption);
            if (LogThrottle.shouldLog(lastPingLogMillis, PING_LOG_THROTTLE_MILLIS)) {
                GtnhVoice.LOG.debug("Voice ping sent (sessionId={})", VoiceProtocol.abbreviateSessionId(sessionId));
            }
        } catch (Exception e) {
            GtnhVoice.LOG.error("Failed to send voice ping", e);
        }
    }

    private void onUdpPacket(@NotNull PacketUdp packetUdp, @NotNull InetSocketAddress sender) {
        VoiceClientSession currentSession = session;
        VoiceSourceManager sourceManager = voiceSourceManager;
        if (currentSession.getState() != VoiceClientSession.State.CONNECTED || sourceManager == null) return;

        if (!packetUdp.getSessionId()
            .equals(currentSession.getSessionId())) {
            if (LogThrottle.shouldLog(lastUnknownSessionLogMillis, LOG_THROTTLE_MILLIS)) {
                GtnhVoice.LOG.warn("Dropped UDP packet with unexpected sessionId from {}", sender);
            }
            return;
        }

        try {
            Packet<?> packet = packetUdp.getPacketUntyped(currentSession.getEncryption());
            if (packet instanceof SourceAudioPacket) {
                handleSourceAudio((SourceAudioPacket) packet, sourceManager, currentSession.getDistance());
            } else if (packet instanceof SourceEndPacket) {
                sourceManager.onSourceEnd((SourceEndPacket) packet);
            }
        } catch (Exception e) {
            if (LogThrottle.shouldLog(lastReadFailureLogMillis, LOG_THROTTLE_MILLIS)) {
                GtnhVoice.LOG.error("Failed to read voice UDP packet from {}", sender, e);
            }
        }
    }

    private void handleSourceAudio(@NotNull SourceAudioPacket audioPacket, @NotNull VoiceSourceManager sourceManager,
        int distance) {
        UUID sourceId = audioPacket.getSourceId();
        PlayerVoiceSettings settings = PlayerVoiceSettings.getInstance();
        if (settings.isMuted(sourceId)) {
            if (settings.markMuteDropLogged(sourceId)) {
                GtnhVoice.LOG.debug("[PlayerVoice] Dropping audio from muted sourceId={}", sourceId);
            }
            return;
        }

        sourceManager.onSourceAudio(audioPacket, distance);
    }

    private void startCaptureSending(UUID sessionId, AesEncryption encryption, byte opusModeOrdinal, int sampleRate) {
        CaptureManager manager = captureManager;
        if (manager == null) {
            GtnhVoice.LOG.warn("Voice connected but no CaptureManager bound yet - mic audio will not be sent");
            return;
        }

        ActivationGate gate = activationGate;
        if (gate == null) {
            GtnhVoice.LOG.warn("Voice connected but no ActivationGate bound yet - mic audio will not be sent");
            return;
        }

        OpusMode[] modes = OpusMode.values();
        OpusMode opusMode = modes[opusModeOrdinal >= 0 && opusModeOrdinal < modes.length ? opusModeOrdinal : 0];

        Runnable resetHook = captureSessionResetHook;
        if (resetHook != null) resetHook.run();

        try {
            captureEncoder = OpusCodecSupplier.createEncoder(sampleRate, false, opusMode, OPUS_MTU_SIZE);
            noiseSuppressionFilter = NoiseSuppressionFilterSupplier.create(true)
                .orElse(null);

            captureSendWorker = new CaptureSendWorker(
                manager.getFrameQueue(),
                captureEncoder,
                noiseSuppressionFilter,
                capturePcmFilterChain,
                udpClient,
                sessionId,
                encryption,
                gate,
                () -> micMonitorActive,
                this::submitMicMonitorFrame,
                this::publishMicLevel);
            captureSendWorker.start();
        } catch (CodecException e) {
            GtnhVoice.LOG.error("Failed to open capture encoder, mic audio will not be sent", e);
        }
    }

    private void closeUdp() {
        sessionListeners.fireSessionStopping();
        stopHandshakeRetry();

        if (pingExecutor != null) {
            pingExecutor.shutdownNow();
            pingExecutor = null;
        }

        if (captureSendWorker != null) {
            captureSendWorker.shutdown();
            try {
                captureSendWorker.join(WORKER_JOIN_TIMEOUT_MILLIS);
            } catch (InterruptedException e) {
                Thread.currentThread()
                    .interrupt();
            }
            if (captureSendWorker.isAlive()) {
                GtnhVoice.LOG.warn(
                    "[Voice] Capture-send worker did not stop within {}ms; proceeding with teardown",
                    WORKER_JOIN_TIMEOUT_MILLIS);
            }
            captureSendWorker = null;
        }

        ActivationGate gate = activationGate;
        if (gate != null) gate.releaseActivations();

        if (captureManager != null) {
            captureManager.stop();
        }

        if (captureEncoder != null) {
            captureEncoder.close();
            captureEncoder = null;
        }

        if (noiseSuppressionFilter != null) {
            noiseSuppressionFilter.close();
            noiseSuppressionFilter = null;
        }

        if (voiceSourceManager != null) {
            voiceSourceManager.stop();
            voiceSourceManager = null;
        }

        if (udpClient != null) {
            udpClient.close();
            udpClient = null;
        }
    }
}
