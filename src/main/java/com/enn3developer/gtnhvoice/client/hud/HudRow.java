package com.enn3developer.gtnhvoice.client.hud;

import java.util.UUID;

import com.cleanroommc.modularui.animation.Animator;
import com.cleanroommc.modularui.api.drawable.IInterpolation;
import com.cleanroommc.modularui.utils.Interpolation;

/**
 * Animated state of one speaker/muted HUD row (vertical reorder slide with arc, horizontal enter/exit, fade).
 */
final class HudRow {

    private static final int SLIDE_DURATION_MS = 250;
    private static final int FADE_DURATION_MS = 150;
    private static final int ROW_ENTER_MS = 350;
    private static final int ROW_ENTER_FADE_MS = 250;
    private static final int ROW_EXIT_MS = 300;
    private static final float ROW_SLIDE_X_PX = 40.0F;
    private static final float ROW_REORDER_ARC_PX = 5.0F;

    final UUID uuid;
    String label = "";
    int dotColor;
    float y;
    float targetY;
    float alpha;
    float xOffset;
    float slideBow;
    float smoothedLevel;
    float motionDim = 1.0F;
    final HudGroupTag tagState = new HudGroupTag();
    boolean dying;
    boolean dead;

    private Animator slide;
    private Animator slideX;
    private Animator fade;

    HudRow(UUID uuid, int startY) {
        this.uuid = uuid;
        this.y = startY;
        this.targetY = startY;
        this.xOffset = -ROW_SLIDE_X_PX;
    }

    void slideTo(int target) {
        this.targetY = target;
        if (this.slide != null) HudAnimations.unregister(this.slide);
        float startY = this.y;
        float startBow = this.slideBow;
        this.slide = HudAnimations.register(
            new Animator().duration(SLIDE_DURATION_MS)
                .curve(Interpolation.CUBIC_OUT)
                .bounds(startY, target)
                .onUpdate(v -> {
                    this.y = (float) v;
                    float progress = Math.abs(target - startY) < 0.001F ? 1.0F
                        : (this.y - startY) / (target - startY);
                    this.slideBow = startBow * (1.0F - progress)
                        + ROW_REORDER_ARC_PX * (float) Math.sin(Math.PI * progress);
                }));
        this.slide.animate();
    }

    private void slideXTo(float target, IInterpolation curve, int duration) {
        if (this.slideX != null) HudAnimations.unregister(this.slideX);
        this.slideX = HudAnimations.register(
            new Animator().duration(duration)
                .curve(curve)
                .bounds(this.xOffset, target)
                .onUpdate(v -> { this.xOffset = (float) v; }));
        this.slideX.animate();
    }

    void fadeTo(float target, IInterpolation curve, int duration, Runnable onFinish) {
        if (this.fade != null) HudAnimations.unregister(this.fade);
        Animator animator = new Animator().duration(duration)
            .curve(curve)
            .bounds(this.alpha, target)
            .onUpdate(v -> { this.alpha = (float) v; });
        if (onFinish != null) animator.onFinish(onFinish);
        this.fade = HudAnimations.register(animator);
        this.fade.animate();
    }

    void enter() {
        slideXTo(0.0F, Interpolation.BACK_OUT, ROW_ENTER_MS);
        fadeTo(1.0F, Interpolation.QUAD_OUT, ROW_ENTER_FADE_MS, null);
    }

    void die() {
        this.dying = true;
        slideXTo(-ROW_SLIDE_X_PX, Interpolation.BACK_IN, ROW_EXIT_MS);
        fadeTo(0.0F, Interpolation.QUAD_IN, ROW_EXIT_MS, () -> this.dead = true);
    }

    void revive() {
        this.dying = false;
        this.dead = false;
        slideXTo(0.0F, Interpolation.BACK_OUT, ROW_ENTER_MS);
        fadeTo(1.0F, Interpolation.QUAD_OUT, FADE_DURATION_MS, null);
    }

    boolean isMoving() {
        return (this.slide != null && this.slide.isAnimating())
            || (this.slideX != null && this.slideX.isAnimating());
    }

    void disposeAnimators() {
        if (this.slide != null) HudAnimations.unregister(this.slide);
        if (this.slideX != null) HudAnimations.unregister(this.slideX);
        if (this.fade != null) HudAnimations.unregister(this.fade);
        this.slide = null;
        this.slideX = null;
        this.fade = null;
        this.tagState.dispose();
    }
}
