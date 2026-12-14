package com.enn3developer.gtnhvoice.network;

import com.enn3developer.gtnhvoice.GtnhVoice;
import com.enn3developer.gtnhvoice.client.ClientPacketHandlers;
import com.enn3developer.gtnhvoice.server.ClientHelloServerHandler;

import cpw.mods.fml.common.network.NetworkRegistry;
import cpw.mods.fml.common.network.simpleimpl.SimpleNetworkWrapper;
import cpw.mods.fml.relauncher.Side;

/**
 * Registers the reliable control channel ("gtnhvoice") and its handshake messages.
 */
public final class NetworkHandler {

    public static final SimpleNetworkWrapper WRAPPER = NetworkRegistry.INSTANCE.newSimpleChannel(VoiceProtocol.CHANNEL);

    /**
     * The one and only serverbound discriminator on this channel (ClientHello). Kept in sync with
     * {@code MixinFMLIndexedMessageToMessageCodec}.
     */
    public static final int SERVERBOUND_DISCRIMINATOR = 0;

    private static boolean initialized;

    public static synchronized void init() {
        if (initialized) return;
        initialized = true;

        int id = 0;
        WRAPPER.registerMessage(ClientHelloServerHandler.class, ClientHelloPacket.class, id++, Side.SERVER);
        WRAPPER.registerMessage(ClientPacketHandlers.ServerHello.class, ServerHelloPacket.class, id++, Side.CLIENT);
        WRAPPER.registerMessage(ClientPacketHandlers.ServerReject.class, ServerRejectPacket.class, id++, Side.CLIENT);
        WRAPPER.registerMessage(
            ClientPacketHandlers.RosterSnapshot.class,
            VoiceRosterSnapshotPacket.class,
            id++,
            Side.CLIENT);
        WRAPPER
            .registerMessage(ClientPacketHandlers.RosterUpdate.class, VoiceRosterUpdatePacket.class, id++, Side.CLIENT);
        WRAPPER
            .registerMessage(ClientPacketHandlers.GroupUpdate.class, VoiceGroupUpdatePacket.class, id++, Side.CLIENT);
        WRAPPER.registerMessage(ClientPacketHandlers.GroupTable.class, VoiceGroupTablePacket.class, id++, Side.CLIENT);

        GtnhVoice.LOG.info(
            "Registered {} control-channel messages on '{}' (hasChannel CLIENT={} SERVER={})",
            id,
            VoiceProtocol.CHANNEL,
            NetworkRegistry.INSTANCE.hasChannel(VoiceProtocol.CHANNEL, Side.CLIENT),
            NetworkRegistry.INSTANCE.hasChannel(VoiceProtocol.CHANNEL, Side.SERVER));
    }

    private NetworkHandler() {}
}
