package com.enn3developer.gtnhvoice.client;

import java.net.InetSocketAddress;
import java.net.SocketAddress;

import com.enn3developer.gtnhvoice.GtnhVoice;

import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;
import cpw.mods.fml.common.network.FMLNetworkEvent;

/** Bridges FML client connection/disconnection events into {@link VoiceClientManager}. */
public class ClientConnectionEventHandler {

    private volatile String pendingConnectHost;

    public void register() {
        FMLCommonHandler.instance()
            .bus()
            .register(this);
    }

    @SubscribeEvent
    public void onConnectedToServer(FMLNetworkEvent.ClientConnectedToServerEvent event) {
        // Deferred by one client tick so the FML channel dispatcher is settled before sending ClientHello.
        pendingConnectHost = resolveHost(event);
    }

    @SubscribeEvent
    public void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;

        String host = pendingConnectHost;
        if (host == null) return;
        pendingConnectHost = null;

        VoiceClientManager.getInstance()
            .onConnectedToServer(host);
    }

    @SubscribeEvent
    public void onDisconnected(FMLNetworkEvent.ClientDisconnectionFromServerEvent event) {
        pendingConnectHost = null;
        GtnhVoice.LOG.info("Disconnected from server, tearing down voice session");
        VoiceClientManager.getInstance()
            .onDisconnected();
    }

    private String resolveHost(FMLNetworkEvent.ClientConnectedToServerEvent event) {
        if (event.isLocal) return "127.0.0.1";

        SocketAddress address = event.manager.getSocketAddress();
        if (address instanceof InetSocketAddress) {
            return ((InetSocketAddress) address).getAddress()
                .getHostAddress();
        }
        return "127.0.0.1";
    }
}
