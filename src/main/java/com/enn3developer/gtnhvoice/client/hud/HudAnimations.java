package com.enn3developer.gtnhvoice.client.hud;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.client.Minecraft;

import com.cleanroommc.modularui.animation.BaseAnimator;
import com.cleanroommc.modularui.animation.IAnimator;
import com.cleanroommc.modularui.animation.ParallelAnimator;

/** Drives MUI2 animators on the in-game HUD independently of {@code AnimatorManager}. */
public final class HudAnimations {

    private static final List<IAnimator> ANIMATORS = new ArrayList<>();
    private static long lastTime = 0L;

    private HudAnimations() {}

    /** Detaches {@code animator} from MUI2's AnimatorManager via a throwaway parent and tracks it here. */
    public static <T extends BaseAnimator<T>> T register(T animator) {
        new ParallelAnimator(animator);
        if (!ANIMATORS.contains(animator)) {
            ANIMATORS.add(animator);
        }
        return animator;
    }

    public static void unregister(IAnimator animator) {
        ANIMATORS.remove(animator);
    }

    static void advanceAll() {
        long time = Minecraft.getSystemTime();
        int elapsed = IAnimator.getTimeDiff(lastTime, time);
        lastTime = time;

        if (elapsed == time || elapsed <= 0 || ANIMATORS.isEmpty()) return;

        for (int i = 0, n = ANIMATORS.size(); i < n; i++) {
            IAnimator animator = ANIMATORS.get(i);
            if (!animator.isPaused()) {
                animator.advance(elapsed);
            }
        }
    }
}
