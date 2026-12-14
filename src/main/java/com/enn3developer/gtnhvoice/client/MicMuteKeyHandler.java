package com.enn3developer.gtnhvoice.client;

import net.minecraft.client.settings.KeyBinding;

import org.jetbrains.annotations.NotNull;
import org.lwjgl.input.Keyboard;

import com.enn3developer.gtnhvoice.GtnhVoice;
import com.enn3developer.gtnhvoice.client.capture.CaptureManager;

import cpw.mods.fml.client.registry.ClientRegistry;
import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;

/** Toggle keybind (default M) for hard microphone self-mute. */
public class MicMuteKeyHandler {

    private static final String CATEGORY = "key.categories.gtnhvoice";

    private final KeyBinding muteKey = new KeyBinding("key.gtnhvoice.microphoneMute", Keyboard.KEY_M, CATEGORY);

    private volatile CaptureManager captureManager;

    public void register() {
        ClientRegistry.registerKeyBinding(muteKey);
        FMLCommonHandler.instance()
            .bus()
            .register(this);
    }

    public void bindCaptureManager(@NotNull CaptureManager captureManager) {
        this.captureManager = captureManager;
    }

    @SubscribeEvent
    public void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;

        if (muteKey.isPressed()) {
            toggleMute();
        }
    }

    private void toggleMute() {
        CaptureManager manager = captureManager;
        if (manager == null) return;

        boolean newMuted = !manager.isMuted();
        manager.setMuted(newMuted);
        GtnhVoice.LOG.debug("[Voice] Microphone {} via keybind", newMuted ? "muted" : "unmuted");
    }
}
