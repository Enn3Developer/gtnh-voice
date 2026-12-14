package com.enn3developer.gtnhvoice.server;

import java.net.InetSocketAddress;
import java.security.KeyPair;
import java.security.PublicKey;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiPredicate;
import java.util.function.Supplier;
import java.util.function.ToIntFunction;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.ChatComponentText;

import org.jetbrains.annotations.NotNull;

import com.enn3developer.gtnhvoice.Config;
import com.enn3developer.gtnhvoice.GtnhVoice;
import com.enn3developer.gtnhvoice.api.server.PacketSender;
import com.enn3developer.gtnhvoice.api.server.PlayerSnapshot;
import com.enn3developer.gtnhvoice.api.server.SessionEndReason;
import com.enn3developer.gtnhvoice.api.server.group.IGroup;
import com.enn3developer.gtnhvoice.api.server.group.RoutingContext;
import com.enn3developer.gtnhvoice.core.api.util.LogThrottle;
import com.enn3developer.gtnhvoice.core.encryption.aes.AesEncryption;
import com.enn3developer.gtnhvoice.core.proto.packets.Packet;
import com.enn3developer.gtnhvoice.core.proto.packets.udp.PacketUdp;
import com.enn3developer.gtnhvoice.core.proto.packets.udp.bothbound.PingPacket;
import com.enn3developer.gtnhvoice.core.proto.packets.udp.clientbound.SourceEndPacket;
import com.enn3developer.gtnhvoice.core.proto.packets.udp.serverbound.PlayerAudioPacket;
import com.enn3developer.gtnhvoice.core.transport.UdpPacketListener;
import com.enn3developer.gtnhvoice.core.transport.UdpTransportServer;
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
import com.enn3developer.gtnhvoice.server.group.GroupManager;
import com.enn3developer.gtnhvoice.server.group.LocalGroup;

import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.PlayerEvent;
import cpw.mods.fml.common.gameevent.TickEvent;

/**
 * Server-side voice session manager: binds UDP transport, runs X25519 handshakes,
 * tracks live sessions and groups, and routes inbound audio packets.
 * Dedicated-server safe (no LWJGL/OpenAL usage).
 */
public final class VoiceServerManager implements UdpPacketListener {

    private static final VoiceServerManager INSTANCE = new VoiceServerManager();

    private static final long SESSION_TIMEOUT_MILLIS = TimeUnit.MINUTES.toMillis(3);
    private static final long REAP_INTERVAL_SECONDS = 30;
    private static final long LOG_THROTTLE_MILLIS = 5000;

    private static final int HELLO_BURST = 5;
    private static final long HELLO_REFILL_INTERVAL_MILLIS = 500;
    private static final int AUDIO_BURST = 100;
    private static final long AUDIO_REFILL_INTERVAL_MILLIS = 20;
    private static final int INBOUND_BURST = 200;
    private static final long INBOUND_REFILL_INTERVAL_MILLIS = 10;

    private final Map<UUID, VoiceServerSession> sessionsBySessionId = new ConcurrentHashMap<>();
    private final Map<UUID, VoiceServerSession> sessionsByPlayerUuid = new ConcurrentHashMap<>();
    private final Map<UUID, VoiceServerSession> sessionsByPlayerUuidView = Collections
        .unmodifiableMap(sessionsByPlayerUuid);
    private final ConcurrentLinkedQueue<Runnable> pendingSends = new ConcurrentLinkedQueue<>();
    private final GroupManager groupManager = new GroupManager(this::onMembershipChanged, this::onGroupTableChanged);
    private final SessionLifecycle sessionLifecycle = new SessionLifecycle(
        pendingSends::add,
        groupManager::onPlayerRemoved);
    private final Supplier<MinecraftServer> minecraftServer;

    private volatile Map<UUID, PlayerSnapshot> positionSnapshot = Collections.emptyMap();

    private final BiPredicate<UUID, IGroup> membershipTest = this::isMemberOf;
    private final ToIntFunction<IGroup> groupIdResolver = groupManager::groupIdOf;
    private UdpTransportServer udpServer;
    private volatile PacketSender udpPacketSender;
    private ScheduledExecutorService reaper;
    private volatile boolean started;

    private final AtomicLong lastUnknownSessionLogMillis = new AtomicLong();
    private final AtomicLong lastReadFailureLogMillis = new AtomicLong();
    private final AtomicLong lastHelloDropLogMillis = new AtomicLong();
    private final AtomicLong lastHandshakeAcceptLogMillis = new AtomicLong();
    private final AtomicLong lastHandshakeRejectLogMillis = new AtomicLong();
    private final AtomicLong lastAudioDropLogMillis = new AtomicLong();
    private final AtomicLong lastAudioReplayLogMillis = new AtomicLong();
    private final AtomicLong lastInboundDropLogMillis = new AtomicLong();

    private final TokenBucketRateLimiter helloRateLimiter = new TokenBucketRateLimiter(
        HELLO_BURST,
        HELLO_REFILL_INTERVAL_MILLIS);
    private final TokenBucketRateLimiter audioRateLimiter = new TokenBucketRateLimiter(
        AUDIO_BURST,
        AUDIO_REFILL_INTERVAL_MILLIS);
    private final TokenBucketRateLimiter inboundRateLimiter = new TokenBucketRateLimiter(
        INBOUND_BURST,
        INBOUND_REFILL_INTERVAL_MILLIS);

    public static VoiceServerManager getInstance() {
        return INSTANCE;
    }

    public GroupManager getGroupManager() {
        return groupManager;
    }

    private VoiceServerManager() {
        this(
            () -> FMLCommonHandler.instance()
                .getMinecraftServerInstance());
    }

    VoiceServerManager(@NotNull Supplier<MinecraftServer> minecraftServer) {
        this.minecraftServer = minecraftServer;
    }

    public SessionLifecycle getSessionLifecycle() {
        return sessionLifecycle;
    }

    public synchronized void start() {
        if (started) return;

        try {
            udpServer = new UdpTransportServer(this);
            InetSocketAddress bound = udpServer.bind("0.0.0.0", Config.udpPort);
            udpPacketSender = udpServer::send;

            reaper = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread thread = new Thread(r, "gtnhvoice-session-reaper");
                thread.setDaemon(true);
                return thread;
            });
            reaper.scheduleAtFixedRate(
                this::reapStaleSessions,
                REAP_INTERVAL_SECONDS,
                REAP_INTERVAL_SECONDS,
                TimeUnit.SECONDS);

            FMLCommonHandler.instance()
                .bus()
                .register(this);

            started = true;
            GtnhVoice.LOG.info(
                "Voice UDP server bound on {} (distance={} opusMode={} frameSize={} sampleRate={})",
                bound,
                Config.distance,
                Config.getOpusMode(),
                Config.frameSize,
                Config.sampleRate);
        } catch (Exception e) {
            GtnhVoice.LOG.error("Failed to bind voice UDP server on port {}", Config.udpPort, e);
            stop();
        }
    }

    public synchronized void stop() {
        started = false;

        if (reaper != null) {
            reaper.shutdownNow();
            reaper = null;
        }

        if (udpServer != null) {
            udpPacketSender = null;
            udpServer.close();
            udpServer = null;
        }

        FMLCommonHandler.instance()
            .bus()
            .unregister(this);

        shutDownSessions();
    }

    void shutDownSessions() {
        sessionLifecycle.drain();

        sessionsBySessionId.clear();
        sessionsByPlayerUuid.clear();
        pendingSends.clear();
        groupManager.clear();
        positionSnapshot = Collections.emptyMap();

        sessionLifecycle.serverStopped();
    }

    public void handleClientHello(@NotNull EntityPlayerMP player, @NotNull ClientHelloPacket packet) {
        UUID playerUuid = player.getGameProfile()
            .getId();

        if (!helloRateLimiter.tryAcquire(playerUuid)) {
            if (LogThrottle.shouldLog(lastHelloDropLogMillis, LOG_THROTTLE_MILLIS)) {
                GtnhVoice.LOG.warn("Rate-limiting voice handshakes from {}", player.getCommandSenderName());
            }
            return;
        }

        GtnhVoice.LOG.debug(
            "Received ClientHelloPacket (protocolVersion={}, modVersion={})",
            packet.getProtocolVersion(),
            packet.getModVersion());

        if (packet.getProtocolVersion() != VoiceProtocol.PROTOCOL_VERSION) {
            rejectHandshake(
                player,
                VoiceProtocol.REASON_VERSION_MISMATCH,
                "[GTNH Voice] Your voice mod is incompatible with this server (client protocol "
                    + packet.getProtocolVersion()
                    + ", server protocol "
                    + VoiceProtocol.PROTOCOL_VERSION
                    + "). Voice chat is disabled.");
            if (LogThrottle.shouldLog(lastHandshakeRejectLogMillis, LOG_THROTTLE_MILLIS)) {
                GtnhVoice.LOG.warn(
                    "Rejected voice handshake from {}: client protocol {} != server protocol {} (mod version {})",
                    player.getCommandSenderName(),
                    packet.getProtocolVersion(),
                    VoiceProtocol.PROTOCOL_VERSION,
                    packet.getModVersion());
            }
            return;
        }

        byte[] clientPublicKey = packet.getPublicKey();
        if (clientPublicKey == null || clientPublicKey.length != VoiceProtocol.X25519_PUBLIC_KEY_LENGTH) {
            rejectHandshake(
                player,
                VoiceProtocol.REASON_HANDSHAKE_FAILED,
                "[GTNH Voice] Voice handshake failed (bad key exchange). Voice chat is disabled.");
            if (LogThrottle.shouldLog(lastHandshakeRejectLogMillis, LOG_THROTTLE_MILLIS)) {
                GtnhVoice.LOG.warn(
                    "Rejected voice handshake from {}: invalid X25519 public key",
                    player.getCommandSenderName());
            }
            return;
        }

        VoiceServerSession existing = sessionsByPlayerUuid.get(playerUuid);
        VoiceServerSession session;
        boolean sendInitialState;
        if (existing != null && Arrays.equals(existing.getClientPublicKey(), clientPublicKey)) {
            // Same ephemeral key: reuse session so retried ServerHello stays byte-identical.
            session = existing;
            sendInitialState = false;
        } else {
            VoiceServerSession rebuilt;
            try {
                rebuilt = createSession(
                    playerUuid,
                    player.getCommandSenderName(),
                    clientPublicKey,
                    player.playerNetServerHandler);
            } catch (RuntimeException e) {
                rejectHandshake(
                    player,
                    VoiceProtocol.REASON_HANDSHAKE_FAILED,
                    "[GTNH Voice] Voice handshake failed (bad key exchange). Voice chat is disabled.");
                if (LogThrottle.shouldLog(lastHandshakeRejectLogMillis, LOG_THROTTLE_MILLIS)) {
                    GtnhVoice.LOG.warn(
                        "Rejected voice handshake from {}: X25519 key agreement failed",
                        player.getCommandSenderName(),
                        e);
                }
                return;
            }

            installSession(rebuilt);
            session = rebuilt;
            sendInitialState = true;
        }

        // Replies are queued to the server tick because early handshake FMLProxyPackets may lack a dispatcher on Netty IO.
        if (sendInitialState) {
            pendingSends.add(() -> sendRosterSnapshot(player, playerUuid));
            pendingSends.add(
                () -> broadcastRosterUpdate(VoiceRosterUpdatePacket.MODE_ADD, playerUuid, session.getPlayerName()));
            pendingSends.add(
                () -> sendGroupUpdate(
                    playerUuid,
                    GroupManager.namesOf(
                        groupManager.groupsOf(playerUuid)
                            .get(0))));
            pendingSends.add(() -> sendGroupTable(playerUuid));
        }

        ServerHelloPacket hello = new ServerHelloPacket(
            VoiceProtocol.PROTOCOL_VERSION,
            session.getSessionId(),
            session.getServerPublicKey(),
            "",
            Config.udpPort,
            Config.distance,
            (byte) Config.getOpusMode()
                .ordinal(),
            Config.frameSize,
            Config.sampleRate,
            0);
        pendingSends.add(() -> NetworkHandler.WRAPPER.sendTo(hello, player));

        if (LogThrottle.shouldLog(lastHandshakeAcceptLogMillis, LOG_THROTTLE_MILLIS)) {
            GtnhVoice.LOG.debug(
                "Accepted voice handshake from {}: sessionId={} udpPort={} distance={} opusMode={} frameSize={} sampleRate={}",
                player.getCommandSenderName(),
                VoiceProtocol.abbreviateSessionId(session.getSessionId()),
                Config.udpPort,
                Config.distance,
                Config.getOpusMode(),
                Config.frameSize,
                Config.sampleRate);
        }
    }

    private VoiceServerSession createSession(UUID playerUuid, String playerName, byte[] clientPublicKey,
        Object owner) {
        UUID sessionId = UUID.randomUUID();

        KeyPair serverKeyPair = VoiceProtocol.generateEphemeralKeyPair();
        PublicKey clientPublic = VoiceProtocol.decodePublicKey(clientPublicKey);
        byte[] sharedSecret = VoiceProtocol.computeSharedSecret(serverKeyPair.getPrivate(), clientPublic);
        byte[] key = VoiceProtocol.deriveKey(sharedSecret);
        AesEncryption encryption = new AesEncryption(key);
        byte[] serverPublicKey = VoiceProtocol.encodePublicKey(serverKeyPair.getPublic());

        VoiceServerSession session = new VoiceServerSession(
            playerUuid,
            playerName,
            sessionId,
            encryption,
            serverPublicKey,
            clientPublicKey,
            owner);

        GtnhVoice.LOG.debug(
            "Created voice session for {}: sessionId={} keyFingerprint={}",
            playerName,
            VoiceProtocol.abbreviateSessionId(sessionId),
            VoiceProtocol.fingerprintKey(key));

        return session;
    }

    void installSession(@NotNull VoiceServerSession session) {
        sessionLifecycle.started(session);

        sessionsBySessionId.put(session.getSessionId(), session);
        VoiceServerSession previous = sessionsByPlayerUuid.put(session.getPlayerUuid(), session);
        if (previous != null) {
            sessionsBySessionId.remove(previous.getSessionId());
            inboundRateLimiter.forget(previous.getSessionId());
        }
    }

    @Override
    public void onPacket(@NotNull PacketUdp packetUdp, @NotNull InetSocketAddress sender) {
        VoiceServerSession session = sessionsBySessionId.get(packetUdp.getSessionId());
        if (session == null) {
            if (LogThrottle.shouldLog(lastUnknownSessionLogMillis, LOG_THROTTLE_MILLIS)) {
                GtnhVoice.LOG.warn("Dropped UDP packet with unknown sessionId from {}", sender);
            }
            return;
        }

        if (!inboundRateLimiter.tryAcquire(packetUdp.getSessionId())) {
            if (LogThrottle.shouldLog(lastInboundDropLogMillis, LOG_THROTTLE_MILLIS)) {
                GtnhVoice.LOG.warn(
                    "Rate-limiting inbound voice UDP from {} (session {})",
                    sender,
                    VoiceProtocol.abbreviateSessionId(session.getSessionId()));
            }
            return;
        }

        try {
            Packet<?> packet = packetUdp.getPacketUntyped(session.getEncryption());
            session.touch(sender, packetUdp.getTimestamp());
            if (packet instanceof PlayerAudioPacket) {
                handleAudio(session, (PlayerAudioPacket) packet);
            }
        } catch (Exception e) {
            if (LogThrottle.shouldLog(lastReadFailureLogMillis, LOG_THROTTLE_MILLIS)) {
                GtnhVoice.LOG.error(
                    "Failed to read UDP packet from {} (secret {})",
                    sender,
                    VoiceProtocol.abbreviateSessionId(session.getSessionId()),
                    e);
            }
        }
    }

    private void handleAudio(@NotNull VoiceServerSession speakerSession, @NotNull PlayerAudioPacket audio) {
        if (!speakerSession.acceptAudioSequence(audio.getSequenceNumber())) {
            if (LogThrottle.shouldLog(lastAudioReplayLogMillis, LOG_THROTTLE_MILLIS)) {
                GtnhVoice.LOG.warn(
                    "Dropping replayed/stale audio from {}: seq={}",
                    speakerSession.getPlayerName(),
                    audio.getSequenceNumber());
            }
            return;
        }

        if (!audioRateLimiter.tryAcquire(speakerSession.getPlayerUuid())) {
            if (LogThrottle.shouldLog(lastAudioDropLogMillis, LOG_THROTTLE_MILLIS)) {
                GtnhVoice.LOG.warn("Rate-limiting audio from {}", speakerSession.getPlayerName());
            }
            return;
        }

        routeAudio(speakerSession, audio);
    }

    private void routeAudio(@NotNull VoiceServerSession speakerSession, @NotNull PlayerAudioPacket audio) {
        PacketSender sender = udpPacketSender;
        if (sender == null) return;

        List<IGroup> groups = groupManager.groupsOf(speakerSession.getPlayerUuid());
        RoutingContext.builder()
            .packetSender(sender)
            .positionSnapshot(positionSnapshot)
            .sessions(sessionsByPlayerUuidView)
            .speakerSession(speakerSession)
            .audio(audio)
            .group(groups.get(0))
            .membershipTest(membershipTest)
            .groupIdResolver(groupIdResolver)
            .buildDriver()
            .route(groups);
    }

    private boolean isMemberOf(@NotNull UUID playerUuid, @NotNull IGroup group) {
        if (LocalGroup.NAME.equals(group.getName())) return true;
        return groupManager.isMember(playerUuid, group);
    }

    @SubscribeEvent
    public void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;

        refreshPositionSnapshot();

        Runnable task;
        while ((task = pendingSends.poll()) != null) {
            task.run();
        }
    }

    private void refreshPositionSnapshot() {
        if (sessionsByPlayerUuid.isEmpty()) {
            if (!positionSnapshot.isEmpty()) positionSnapshot = Collections.emptyMap();
            return;
        }

        MinecraftServer server = minecraftServer.get();
        if (server == null) return;

        List<EntityPlayerMP> players = server.getConfigurationManager().playerEntityList;
        Map<UUID, PlayerSnapshot> next = new HashMap<>(players.size());
        for (EntityPlayerMP player : players) {
            UUID uuid = player.getGameProfile()
                .getId();
            next.put(
                uuid,
                new PlayerSnapshot(
                    uuid,
                    player.getCommandSenderName(),
                    player.posX,
                    player.posY,
                    player.posZ,
                    player.dimension));
        }

        positionSnapshot = next;
    }

    @SubscribeEvent
    public void onPlayerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        UUID playerUuid = event.player.getGameProfile()
            .getId();
        helloRateLimiter.forget(playerUuid);
        audioRateLimiter.forget(playerUuid);

        endSessionOnLogout(playerUuid, ((EntityPlayerMP) event.player).playerNetServerHandler);
    }

    void endSessionOnLogout(@NotNull UUID playerUuid, @NotNull Object connection) {
        VoiceServerSession session = sessionsByPlayerUuid.get(playerUuid);
        if (session == null) return;

        if (session.getOwner() != connection) {
            GtnhVoice.LOG.debug(
                "Ignoring stale voice logout for {} - session belongs to a newer connection",
                session.getPlayerName());
            return;
        }
        if (!sessionsByPlayerUuid.remove(playerUuid, session)) return;

        sessionsBySessionId.remove(session.getSessionId());
        GtnhVoice.LOG.info("Voice session ended for {} (logout)", session.getPlayerName());
        endSession(session, SessionEndReason.LOGOUT);
    }

    private void endSession(VoiceServerSession session, SessionEndReason reason) {
        inboundRateLimiter.forget(session.getSessionId());
        broadcastSourceEnd(session);
        pendingSends.add(
            () -> broadcastRosterUpdate(
                VoiceRosterUpdatePacket.MODE_REMOVE,
                session.getPlayerUuid(),
                session.getPlayerName()));
        sessionLifecycle.ended(session, reason);
    }

    private void sendRosterSnapshot(@NotNull EntityPlayerMP recipient, @NotNull UUID excludeUuid) {
        Map<UUID, String> snapshot = new HashMap<>();
        for (VoiceServerSession s : sessionsByPlayerUuid.values()) {
            if (s.getPlayerUuid()
                .equals(excludeUuid)) continue;
            snapshot.put(s.getPlayerUuid(), s.getPlayerName());
        }

        NetworkHandler.WRAPPER
            .sendTo(new VoiceRosterSnapshotPacket(VoiceProtocol.PROTOCOL_VERSION, snapshot), recipient);

        GtnhVoice.LOG.debug(
            "Sent voice roster snapshot to {} ({} entries)",
            recipient.getCommandSenderName(),
            snapshot.size());
    }

    private void rejectHandshake(@NotNull EntityPlayerMP player, byte reason, @NotNull String chatMessage) {
        pendingSends.add(() -> {
            NetworkHandler.WRAPPER.sendTo(new ServerRejectPacket(VoiceProtocol.PROTOCOL_VERSION, reason), player);
            player.addChatMessage(new ChatComponentText(chatMessage));
        });
    }

    private EntityPlayerMP findOnlinePlayer(@NotNull UUID playerUuid) {
        MinecraftServer server = minecraftServer.get();
        if (server == null) return null;

        for (EntityPlayerMP player : server.getConfigurationManager().playerEntityList) {
            if (player.getGameProfile()
                .getId()
                .equals(playerUuid)) {
                return player;
            }
        }
        return null;
    }

    private void broadcastRosterUpdate(byte mode, @NotNull UUID subjectUuid, @NotNull String subjectName) {
        MinecraftServer server = minecraftServer.get();
        if (server == null) return;

        VoiceRosterUpdatePacket packet = new VoiceRosterUpdatePacket(
            VoiceProtocol.PROTOCOL_VERSION,
            mode,
            subjectUuid,
            subjectName);

        int sentTo = 0;
        for (EntityPlayerMP recipient : server.getConfigurationManager().playerEntityList) {
            UUID recipientUuid = recipient.getGameProfile()
                .getId();
            if (recipientUuid.equals(subjectUuid) || !sessionsByPlayerUuid.containsKey(recipientUuid)) continue;

            NetworkHandler.WRAPPER.sendTo(packet, recipient);
            sentTo++;
        }

        GtnhVoice.LOG.debug(
            "Broadcast voice roster {} for {} ({}) to {} recipient(s)",
            mode == VoiceRosterUpdatePacket.MODE_ADD ? "ADD" : "REMOVE",
            subjectName,
            subjectUuid,
            sentTo);
    }

    private void onMembershipChanged(@NotNull UUID playerUuid, @NotNull List<IGroup> groups) {
        GroupNames topGroup = GroupManager.namesOf(groups.get(0));
        pendingSends.add(() -> sendGroupUpdate(playerUuid, topGroup));
    }

    private void onGroupTableChanged() {
        pendingSends.add(this::broadcastGroupTable);
    }

    private void broadcastGroupTable() {
        if (sessionsByPlayerUuid.isEmpty()) return;

        MinecraftServer server = minecraftServer.get();
        if (server == null) return;

        VoiceGroupTablePacket packet = new VoiceGroupTablePacket(
            VoiceProtocol.PROTOCOL_VERSION,
            groupManager.groupTableView());
        for (EntityPlayerMP player : server.getConfigurationManager().playerEntityList) {
            UUID uuid = player.getGameProfile()
                .getId();
            if (!sessionsByPlayerUuid.containsKey(uuid)) continue;

            NetworkHandler.WRAPPER.sendTo(packet, player);
        }
    }

    private void sendGroupTable(@NotNull UUID playerUuid) {
        if (!sessionsByPlayerUuid.containsKey(playerUuid)) return;

        EntityPlayerMP player = findOnlinePlayer(playerUuid);
        if (player == null) return;

        NetworkHandler.WRAPPER.sendTo(
            new VoiceGroupTablePacket(VoiceProtocol.PROTOCOL_VERSION, groupManager.groupTableView()),
            player);
    }

    private void sendGroupUpdate(@NotNull UUID playerUuid, @NotNull GroupNames group) {
        if (!sessionsByPlayerUuid.containsKey(playerUuid)) return;

        EntityPlayerMP player = findOnlinePlayer(playerUuid);
        if (player == null) return;

        NetworkHandler.WRAPPER.sendTo(
            new VoiceGroupUpdatePacket(
                VoiceProtocol.PROTOCOL_VERSION,
                group.displayName(),
                group.displayComponentJson()),
            player);
        GtnhVoice.LOG.debug(
            "Sent voice group update to {}: '{}'",
            player.getCommandSenderName(),
            group.displayName());
    }

    private void broadcastSourceEnd(@NotNull VoiceServerSession endedSession) {
        UdpTransportServer server = udpServer;
        if (server == null) return;

        SourceEndPacket packet = new SourceEndPacket(endedSession.getPlayerUuid());

        int sentTo = 0;
        for (VoiceServerSession recipientSession : sessionsByPlayerUuid.values()) {
            InetSocketAddress recipientAddress = recipientSession.getLastAddress();
            if (recipientAddress == null) continue;

            server.send(packet, recipientSession.getSessionId(), recipientSession.getEncryption(), recipientAddress);
            sentTo++;
        }

        GtnhVoice.LOG.debug(
            "Emitted SourceEnd for {} (sourceId={}) to {} voice session(s)",
            endedSession.getPlayerName(),
            endedSession.getPlayerUuid(),
            sentTo);
    }

    private void reapStaleSessions() {
        reapStaleSessions(System.currentTimeMillis());
    }

    void reapStaleSessions(long now) {
        Iterator<Map.Entry<UUID, VoiceServerSession>> it = sessionsBySessionId.entrySet()
            .iterator();
        while (it.hasNext()) {
            VoiceServerSession session = it.next()
                .getValue();
            if (now - session.getLastSeenMillis() <= SESSION_TIMEOUT_MILLIS) continue;

            it.remove();
            if (!sessionsByPlayerUuid.remove(session.getPlayerUuid(), session)) continue;

            GtnhVoice.LOG.info(
                "Reaped stale voice session for {} (secret {}, no traffic for {}ms)",
                session.getPlayerName(),
                VoiceProtocol.abbreviateSessionId(session.getSessionId()),
                now - session.getLastSeenMillis());
            endSession(session, SessionEndReason.TIMED_OUT);
        }
    }
}
