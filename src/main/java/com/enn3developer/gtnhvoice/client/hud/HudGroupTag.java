package com.enn3developer.gtnhvoice.client.hud;

import net.minecraft.client.Minecraft;

import com.cleanroommc.modularui.animation.Animator;
import com.cleanroommc.modularui.utils.Interpolation;

/**
 * Animated {@code [group]} tag rendered after a HUD row label: on group change, old characters crumble
 * with staggered gravity while the new name fades in and the closing bracket slides smoothly.
 */
final class HudGroupTag {

    private static final int GROUP_CHANGE_MS = 600;
    private static final float GROUP_CRUMBLE_STAGGER = 0.3F;
    private static final float GROUP_FALL_PX = VoiceHudRenderer.LINE_HEIGHT * 1.5F;

    private String current = "";
    private String crumbling;
    private float t = 1.0F;
    private Animator anim;

    void retarget(String newTag) {
        if (newTag.equals(current)) return;

        crumbling = current;
        current = newTag;
        t = 0.0F;
        if (anim != null) HudAnimations.unregister(anim);
        anim = HudAnimations.register(
            new Animator().duration(GROUP_CHANGE_MS)
                .curve(Interpolation.LINEAR)
                .bounds(0.0F, 1.0F)
                .onUpdate(v -> { this.t = (float) v; })
                .onFinish(() -> this.crumbling = null));
        anim.animate();
    }

    void dispose() {
        if (anim != null) HudAnimations.unregister(anim);
        anim = null;
    }

    void reset() {
        dispose();
        current = "";
        crumbling = null;
        t = 1.0F;
    }

    void draw(Minecraft mc, int x, int y, float alpha) {
        boolean transitioning = crumbling != null && t < 1.0F;
        if (current.isEmpty() && !transitioning) return;

        int oldWidth = transitioning ? mc.fontRenderer.getStringWidth(crumbling) : 0;
        int newWidth = mc.fontRenderer.getStringWidth(current);
        float smooth = t * t * (3 - 2 * t);
        float width = transitioning ? oldWidth + (newWidth - oldWidth) * smooth : newWidth;

        int bracketW = mc.fontRenderer.getStringWidth("[");
        float bracketAlpha = current.isEmpty() ? alpha * (1.0F - t) : alpha;
        int bracketArgb = argb(bracketAlpha);
        if ((bracketArgb >>> 24) >= 8) {
            mc.fontRenderer.drawStringWithShadow("[", x, y, bracketArgb);
            mc.fontRenderer.drawStringWithShadow("]", x + bracketW + Math.round(width), y, bracketArgb);
        }

        int contentX = x + bracketW;
        if (transitioning) drawCrumbling(mc, contentX, y, alpha);

        float inAlpha = transitioning ? alpha * clamp01((t - 0.35F) / 0.5F) : alpha;
        int inArgb = argb(inAlpha);
        if (!current.isEmpty() && (inArgb >>> 24) >= 8) {
            mc.fontRenderer.drawStringWithShadow(current, contentX, y, inArgb);
        }
    }

    private void drawCrumbling(Minecraft mc, int x, int y, float alpha) {
        int charX = x;
        for (int i = 0; i < crumbling.length(); i++) {
            String glyph = String.valueOf(crumbling.charAt(i));
            int glyphWidth = mc.fontRenderer.getStringWidth(glyph);
            float delay = ((i * 7919) % 100) / 100.0F * GROUP_CRUMBLE_STAGGER;
            float tt = clamp01((t - delay) / (1.0F - GROUP_CRUMBLE_STAGGER));
            int argb = argb(alpha * (1.0F - tt));
            if ((argb >>> 24) >= 8) {
                mc.fontRenderer.drawStringWithShadow(glyph, charX, Math.round(y + GROUP_FALL_PX * tt * tt), argb);
            }
            charX += glyphWidth;
        }
    }

    private static int argb(float alpha) {
        return (Math.round(clamp01(alpha) * 255.0F) << 24) | VoiceHudRenderer.TEXT_RGB;
    }

    private static float clamp01(float value) {
        return Math.max(0.0F, Math.min(1.0F, value));
    }
}
