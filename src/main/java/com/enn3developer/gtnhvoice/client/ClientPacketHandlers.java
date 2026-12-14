package com.enn3developer.gtnhvoice.client;

import java.util.function.Consumer;

import com.enn3developer.gtnhvoice.GtnhVoice;
import com.enn3developer.gtnhvoice.network.ServerHelloPacket;
import com.enn3developer.gtnhvoice.network.ServerRejectPacket;
import com.enn3developer.gtnhvoice.network.VoiceGroupTablePacket;
import com.enn3developer.gtnhvoice.network.VoiceGroupUpdatePacket;
import com.enn3developer.gtnhvoice.network.VoiceRosterSnapshotPacket;
import com.enn3developer.gtnhvoice.network.VoiceRosterUpdatePacket;

import cpw.mods.fml.common.network.simpleimpl.IMessage;
import cpw.mods.fml.common.network.simpleimpl.IMessageHandler;
import cpw.mods.fml.common.network.simpleimpl.MessageContext;

/**
 * Client-side FML channel message handlers. Each catches all Throwables because FML's custom-channel
 * pipeline does not reliably surface exceptions from {@link IMessageHandler#onMessage}.
 */
public final class ClientPacketHandlers {

    private ClientPacketHandlers() {}

    private static <T extends IMessage> IMessage dispatch(T message, String name, Consumer<T> handler) {
        try {
            handler.accept(message);
        } catch (Throwable t) {
            GtnhVoice.LOG.error("Failed to handle {}", name, t);
        }
        return null;
    }

    public static final class ServerHello implements IMessageHandler<ServerHelloPacket, IMessage> {

        @Override
        public IMessage onMessage(ServerHelloPacket message, MessageContext ctx) {
            GtnhVoice.LOG.debug("Received ServerHelloPacket (protocolVersion={})", message.getProtocolVersion());
            return dispatch(message, "ServerHelloPacket", VoiceClientManager.getInstance()::handleServerHello);
        }
    }

    public static final class ServerReject implements IMessageHandler<ServerRejectPacket, IMessage> {

        @Override
        public IMessage onMessage(ServerRejectPacket message, MessageContext ctx) {
            GtnhVoice.LOG.warn(
                "Received ServerRejectPacket (serverProtocol={}, reason={})",
                message.getServerProtocolVersion(),
                message.getReason());
            return dispatch(message, "ServerRejectPacket", VoiceClientManager.getInstance()::handleServerReject);
        }
    }

    public static final class RosterSnapshot implements IMessageHandler<VoiceRosterSnapshotPacket, IMessage> {

        @Override
        public IMessage onMessage(VoiceRosterSnapshotPacket message, MessageContext ctx) {
            return dispatch(
                message,
                "VoiceRosterSnapshotPacket",
                VoiceClientManager.getInstance()::handleRosterSnapshot);
        }
    }

    public static final class RosterUpdate implements IMessageHandler<VoiceRosterUpdatePacket, IMessage> {

        @Override
        public IMessage onMessage(VoiceRosterUpdatePacket message, MessageContext ctx) {
            return dispatch(message, "VoiceRosterUpdatePacket", VoiceClientManager.getInstance()::handleRosterUpdate);
        }
    }

    public static final class GroupUpdate implements IMessageHandler<VoiceGroupUpdatePacket, IMessage> {

        @Override
        public IMessage onMessage(VoiceGroupUpdatePacket message, MessageContext ctx) {
            return dispatch(message, "VoiceGroupUpdatePacket", VoiceClientManager.getInstance()::handleGroupUpdate);
        }
    }

    public static final class GroupTable implements IMessageHandler<VoiceGroupTablePacket, IMessage> {

        @Override
        public IMessage onMessage(VoiceGroupTablePacket message, MessageContext ctx) {
            return dispatch(message, "VoiceGroupTablePacket", VoiceClientManager.getInstance()::handleGroupTable);
        }
    }
}
