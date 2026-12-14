package com.enn3developer.gtnhvoice.server;

import net.minecraft.entity.player.EntityPlayerMP;

import com.enn3developer.gtnhvoice.GtnhVoice;
import com.enn3developer.gtnhvoice.network.ClientHelloPacket;

import cpw.mods.fml.common.network.simpleimpl.IMessage;
import cpw.mods.fml.common.network.simpleimpl.IMessageHandler;
import cpw.mods.fml.common.network.simpleimpl.MessageContext;

/** Dispatches {@link ClientHelloPacket} to {@link VoiceServerManager} on the Netty IO thread. */
public class ClientHelloServerHandler implements IMessageHandler<ClientHelloPacket, IMessage> {

    @Override
    public IMessage onMessage(ClientHelloPacket message, MessageContext ctx) {
        try {
            EntityPlayerMP player = ctx.getServerHandler().playerEntity;
            VoiceServerManager.getInstance()
                .handleClientHello(player, message);
        } catch (Throwable t) {
            GtnhVoice.LOG.error("Failed to handle ClientHelloPacket", t);
        }
        return null;
    }
}
