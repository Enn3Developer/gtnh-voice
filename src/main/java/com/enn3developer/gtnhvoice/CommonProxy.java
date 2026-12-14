package com.enn3developer.gtnhvoice;

import com.enn3developer.gtnhvoice.network.NetworkHandler;
import com.enn3developer.gtnhvoice.server.VoiceGroupCommand;
import com.enn3developer.gtnhvoice.server.VoiceServerManager;

import cpw.mods.fml.common.event.FMLInitializationEvent;
import cpw.mods.fml.common.event.FMLPostInitializationEvent;
import cpw.mods.fml.common.event.FMLPreInitializationEvent;
import cpw.mods.fml.common.event.FMLServerStartingEvent;
import cpw.mods.fml.common.event.FMLServerStoppingEvent;

public class CommonProxy {

    public void preInit(FMLPreInitializationEvent event) {
        Config.synchronizeConfiguration(event.getSuggestedConfigurationFile());
        GtnhVoice.LOG.info("Loading GTNH Voice {}", Tags.VERSION);
        NetworkHandler.init();
    }

    public void init(FMLInitializationEvent ignoredEvent) {}

    public void postInit(FMLPostInitializationEvent ignoredEvent) {}

    public void serverStarting(FMLServerStartingEvent event) {
        event.registerServerCommand(new VoiceGroupCommand());
        VoiceServerManager.getInstance()
            .start();
    }

    public void serverStopping(FMLServerStoppingEvent ignoredEvent) {
        VoiceServerManager.getInstance()
            .stop();
    }
}
