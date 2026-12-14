package com.enn3developer.gtnhvoice.client.hud;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraftforge.client.event.RenderGameOverlayEvent;
import net.minecraftforge.common.MinecraftForge;

import org.lwjgl.opengl.GL11;

import com.cleanroommc.modularui.screen.ModularScreen;

import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;
import me.eigenraven.lwjgl3ify.api.Lwjgl3Aware;

/** Renders a non-interactive MUI2 {@link ModularScreen} as an in-game HUD overlay. */
@Lwjgl3Aware
public class ModularHud {

    private final ModularScreen screen;
    private int lastWidth = -1;
    private int lastHeight = -1;

    public ModularHud(ModularScreen screen) {
        this.screen = screen;
        this.screen.constructOverlay(new GuiScreen() {});
    }

    public void register() {
        MinecraftForge.EVENT_BUS.register(this);
        FMLCommonHandler.instance()
            .bus()
            .register(this);
    }

    public ModularScreen getScreen() {
        return screen;
    }

    @SubscribeEvent
    public void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.theWorld == null || mc.thePlayer == null) return;
        this.screen.onUpdate();
    }

    @SubscribeEvent(receiveCanceled = true)
    public void onRenderHud(RenderGameOverlayEvent.Post event) {
        if (event.type != RenderGameOverlayEvent.ElementType.ALL) return;
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.theWorld == null || mc.thePlayer == null) return;

        HudAnimations.advanceAll();

        ScaledResolution res = new ScaledResolution(mc, mc.displayWidth, mc.displayHeight);
        int w = res.getScaledWidth();
        int h = res.getScaledHeight();
        if (w != this.lastWidth || h != this.lastHeight) {
            this.lastWidth = w;
            this.lastHeight = h;
            this.screen.onResize(w, h);
        }

        this.screen.getContext()
            .updateState(-9999, -9999, event.partialTicks);
        this.screen.onFrameUpdate();

        GL11.glPushAttrib(
            GL11.GL_ENABLE_BIT | GL11.GL_COLOR_BUFFER_BIT | GL11.GL_CURRENT_BIT | GL11.GL_LIGHTING_BIT);
        try {
            GL11.glColor4f(1f, 1f, 1f, 1f);
            GL11.glEnable(GL11.GL_BLEND);
            GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
            this.screen.drawScreen();
        } finally {
            GL11.glPopAttrib();
        }
    }
}
