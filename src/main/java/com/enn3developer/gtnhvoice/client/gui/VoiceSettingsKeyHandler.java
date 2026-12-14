package com.enn3developer.gtnhvoice.client.gui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.settings.KeyBinding;

import org.lwjgl.input.Keyboard;

import com.cleanroommc.modularui.factory.ClientGUI;

import cpw.mods.fml.client.registry.ClientRegistry;
import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;

/** Opens {@link VoiceSettingsScreen} on keybind (default comma). */
public class VoiceSettingsKeyHandler {

    private static final String CATEGORY = "key.categories.gtnhvoice";

    private final KeyBinding openSettingsKey = new KeyBinding(
        "key.gtnhvoice.openSettings",
        Keyboard.KEY_COMMA,
        CATEGORY);

    private boolean keyWasDown;

    public void register() {
        ClientRegistry.registerKeyBinding(openSettingsKey);
        FMLCommonHandler.instance()
            .bus()
            .register(this);
    }

    @SubscribeEvent
    public void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;

        boolean keyDown = openSettingsKey.getIsKeyPressed();
        boolean pressedThisTick = keyDown && !keyWasDown;
        keyWasDown = keyDown;

        if (!pressedThisTick) return;

        Minecraft mc = Minecraft.getMinecraft();
        if (mc.currentScreen != null) return;

        ClientGUI.open(new VoiceSettingsScreen());
    }
}
