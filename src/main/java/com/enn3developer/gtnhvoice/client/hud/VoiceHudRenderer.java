package com.enn3developer.gtnhvoice.client.hud;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import net.minecraft.client.Minecraft;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraftforge.client.event.ClientChatReceivedEvent;
import net.minecraftforge.common.MinecraftForge;

import org.lwjgl.opengl.GL11;

import com.cleanroommc.modularui.animation.Animator;
import com.cleanroommc.modularui.api.drawable.IDrawable;
import com.cleanroommc.modularui.drawable.GuiDraw;
import com.cleanroommc.modularui.screen.ModularPanel;
import com.cleanroommc.modularui.screen.ModularScreen;
import com.cleanroommc.modularui.screen.viewport.ModularGuiContext;
import com.cleanroommc.modularui.theme.WidgetThemeEntry;
import com.cleanroommc.modularui.utils.Interpolation;
import com.cleanroommc.modularui.utils.Platform;
import com.cleanroommc.modularui.widget.Widget;
import com.enn3developer.gtnhvoice.Config;
import com.enn3developer.gtnhvoice.GtnhVoice;
import com.enn3developer.gtnhvoice.client.PlayerVoiceSettings;
import com.enn3developer.gtnhvoice.client.VoiceClientManager;
import com.enn3developer.gtnhvoice.client.VoiceClientSession;
import com.enn3developer.gtnhvoice.client.VoiceSkinIcons;
import com.enn3developer.gtnhvoice.client.playback.PlaybackManager;
import com.enn3developer.gtnhvoice.client.source.VoiceSourceManager;

import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import me.eigenraven.lwjgl3ify.api.Lwjgl3Aware;

/**
 * The "who's talking" HUD: bottom-left list anchored on a pinned self row, with muted/speaking players
 * stacking upward above it. Purely a read/render layer driven by {@link ModularHud} and {@link HudAnimations}.
 */
@Lwjgl3Aware
public class VoiceHudRenderer {

    private static final int DOT_SIZE = 6;
    private static final int DOT_TEXT_GAP = 4;
    private static final int HEAD_SIZE = 8;
    private static final int HEAD_TEXT_GAP = 3;
    static final int LINE_HEIGHT = 10;
    private static final int MARGIN = 2;
    private static final int SPEAKING_DOT_COLOR = 0xFF55FF55;
    private static final int MUTED_DOT_COLOR = 0xFFFF5555;
    private static final int IDLE_DOT_COLOR = 0xFF888888;
    static final int TEXT_RGB = 0xFFFFFF;

    private static final float ROW_MOTION_ALPHA = 0.85F;
    private static final float MOTION_DIM_TAU_MS = 60.0F;
    private static final long SPEAKING_LINGER_MS = 5_000L;

    private static final float SCREEN_HIDDEN_ALPHA = 0.0F;
    private static final float CHAT_DIM_ALPHA = 0.3F;
    private static final long CHAT_DIM_HOLD_MS = 10_000L;
    private static final int HUD_FADE_MS = 250;

    private static final int SELF_COLOR_FADE_MS = 150;
    private static final int SELF_SHAPE_MORPH_MS = 200;
    private static final int SELF_UNMUTE_MORPH_MS = 550;
    private static final int BAR_GAP = 3;
    private static final int INDICATOR_WIDTH = (DOT_SIZE / 3) * 3 + BAR_GAP * 2;
    private static final long PULSE_PERIOD_MS = 900L;
    private static final float PULSE_MIN_ALPHA = 0.75F;
    private static final float LEVEL_ATTACK_TAU_MS = 90.0F;
    private static final float LEVEL_RELEASE_TAU_MS = 220.0F;
    private static final float SELF_WIDEN_PX = 3.0F;

    private static final Comparator<TargetRow> BY_LABEL_CI = (a, b) -> String.CASE_INSENSITIVE_ORDER
        .compare(a.label, b.label);

    private static volatile long lastChatAtMillis = Long.MIN_VALUE / 2;

    private static float unmuteSquareness(float p, float start) {
        if (p < 0.35F) return start;
        if (p < 0.65F) {
            float t = (p - 0.35F) / 0.3F;
            float smooth = t * t * (3 - 2 * t);
            return start + (-0.25F - start) * smooth;
        }
        float t = (p - 0.65F) / 0.35F;
        return -0.25F * (1 - t) * (float) Math.cos(t * 2.5F * Math.PI);
    }

    private static float unmuteHeightSquareness(float p, float start) {
        if (p < 0.65F) return start;
        float t = (p - 0.65F) / 0.35F;
        float smooth = t * t * (3 - 2 * t);
        return start * (1 - smooth);
    }

    private static float unmuteWiden(float p) {
        if (p < 0.35F) {
            float t = p / 0.35F;
            if (t < 0.5F) return (float) Math.sin(Math.PI * (t / 0.5F));
            return (float) Math.sin(Math.PI / 2 * ((t - 0.5F) / 0.5F));
        }
        if (p < 0.65F) return 1.0F - (p - 0.35F) / 0.3F;
        return 0.0F;
    }

    public void register() {
        MinecraftForge.EVENT_BUS.register(this);
        new ModularHud(createScreen()).register();
    }

    @SubscribeEvent
    public void onChatReceived(ClientChatReceivedEvent event) {
        lastChatAtMillis = Minecraft.getSystemTime();
    }

    private static ModularScreen createScreen() {
        ModularPanel panel = ModularPanel.defaultPanel("voice_hud")
            .full()
            .background(IDrawable.EMPTY)
            .child(new SpeakerListWidget().full());
        return new ModularScreen(GtnhVoice.MODID, panel);
    }

    public static class SpeakerListWidget extends Widget<SpeakerListWidget> {

        private final LinkedHashMap<UUID, HudRow> rows = new LinkedHashMap<>();
        private final Map<UUID, Long> lastSpeakingAtMillis = new HashMap<>();

        // Reusable per-frame scratch collections (render-thread only) to avoid GC churn at high FPS.
        private final List<TargetRow> mutedScratch = new ArrayList<>();
        private final List<TargetRow> speakingScratch = new ArrayList<>();
        private final List<TargetRow> targetsScratch = new ArrayList<>();
        private final Set<UUID> mutedIdsScratch = new HashSet<>();
        private final Set<UUID> liveIdsScratch = new HashSet<>();
        private final Set<UUID> targetIdsScratch = new HashSet<>();

        private float hudAlpha = 1.0F;
        private float hudTargetAlpha = 1.0F;
        private Animator hudFade;

        private int selfColorFrom = IDLE_DOT_COLOR;
        private int selfColorTo = IDLE_DOT_COLOR;
        private float selfColorT = 1.0F;
        private Animator selfColorAnim;
        private float smoothedMicLevel;
        private long lastLevelFrameMillis;

        private final HudGroupTag selfTagState = new HudGroupTag();
        private float selfSquareness;
        private float selfHeightSquareness;
        private float selfSquarenessTarget;
        private float selfWiden;
        private Animator selfShapeAnim;

        @Override
        public void draw(ModularGuiContext context, WidgetThemeEntry<?> widgetTheme) {
            Minecraft mc = Minecraft.getMinecraft();
            VoiceClientManager clientManager = VoiceClientManager.getInstance();

            boolean visible = Config.hudEnabled && clientManager.getSession()
                .getState() == VoiceClientSession.State.CONNECTED;
            if (!visible) {
                clearRows();
                return;
            }

            int selfY = getArea().h() - MARGIN - LINE_HEIGHT;
            long now = Minecraft.getSystemTime();

            updateHudFade(mc, now);
            reconcile(clientManager, selfY, now);
            prune();

            float dt = lastLevelFrameMillis == 0 ? 16.0F : Math.min(100L, now - lastLevelFrameMillis);
            lastLevelFrameMillis = now;

            float speakPulse = PULSE_MIN_ALPHA + (1.0F - PULSE_MIN_ALPHA)
                * (0.5F + 0.5F * (float) Math.sin(now * (Math.PI * 2 / PULSE_PERIOD_MS)));

            VoiceSourceManager sourceManager = clientManager.getVoiceSourceManager();
            PlaybackManager playback = sourceManager == null ? null : sourceManager.getPlaybackManager();
            float motionEase = 1.0F - (float) Math.exp(-dt / MOTION_DIM_TAU_MS);

            for (HudRow row : rows.values()) {
                int rowX = MARGIN + Math.round(row.xOffset + row.slideBow);
                float dimTarget = row.isMoving() ? ROW_MOTION_ALPHA : 1.0F;
                row.motionDim += (dimTarget - row.motionDim) * motionEase;
                float rowAlpha = row.alpha * hudAlpha * row.motionDim;

                if (row.dotColor == SPEAKING_DOT_COLOR) {
                    float rowLevel = playback == null ? 0.0F : playback.sourceLevel(row.uuid);
                    row.smoothedLevel = smoothLevel(row.smoothedLevel, rowLevel, dt);
                    drawMeterRow(
                        mc,
                        row.uuid,
                        row.label,
                        rowX,
                        Math.round(row.y),
                        row.dotColor,
                        rowAlpha,
                        speakPulse,
                        row.smoothedLevel,
                        0.0F,
                        0.0F,
                        0.0F,
                        row.tagState);
                } else {
                    drawRow(mc, row.uuid, row.label, rowX, Math.round(row.y), row.dotColor, rowAlpha, row.tagState);
                }
            }

            boolean selfMuted = clientManager.isMuted();
            boolean selfSpeaking = !selfMuted && clientManager.isSpeaking();
            EntityPlayer self = mc.thePlayer;
            updateSelfColor(
                selfMuted ? MUTED_DOT_COLOR : selfSpeaking ? SPEAKING_DOT_COLOR : IDLE_DOT_COLOR);
            updateSelfShape(selfMuted);

            smoothedMicLevel = smoothLevel(smoothedMicLevel, clientManager.getMicLevel(), dt);
            selfTagState.retarget(clientManager.getGroupDisplayName());
            drawMeterRow(
                mc,
                self.getGameProfile()
                    .getId(),
                self.getCommandSenderName(),
                MARGIN,
                selfY,
                lerpColor(selfColorFrom, selfColorTo, selfColorT),
                hudAlpha,
                selfSpeaking ? speakPulse : 1.0F,
                smoothedMicLevel,
                selfSquareness,
                selfHeightSquareness,
                selfWiden,
                selfTagState);
        }

        private static float smoothLevel(float current, float target, float dt) {
            float tau = target > current ? LEVEL_ATTACK_TAU_MS : LEVEL_RELEASE_TAU_MS;
            return current + (target - current) * (1.0F - (float) Math.exp(-dt / tau));
        }

        private void updateSelfShape(boolean muted) {
            float target = muted ? 1.0F : 0.0F;
            if (target == selfSquarenessTarget) return;

            selfSquarenessTarget = target;
            if (this.selfShapeAnim != null) HudAnimations.unregister(this.selfShapeAnim);
            if (muted) {
                this.selfWiden = 0.0F;
                this.selfShapeAnim = HudAnimations.register(
                    new Animator().duration(SELF_SHAPE_MORPH_MS)
                        .curve(Interpolation.QUAD_OUT)
                        .bounds(this.selfSquareness, target)
                        .onUpdate(v -> {
                            this.selfSquareness = (float) v;
                            this.selfHeightSquareness = (float) v;
                        }));
            } else {
                float startSquareness = this.selfSquareness;
                float startHeight = this.selfHeightSquareness;
                this.selfShapeAnim = HudAnimations.register(
                    new Animator().duration(SELF_UNMUTE_MORPH_MS)
                        .curve(Interpolation.LINEAR)
                        .bounds(0.0F, 1.0F)
                        .onUpdate(v -> {
                            float p = (float) v;
                            this.selfSquareness = unmuteSquareness(p, startSquareness);
                            this.selfHeightSquareness = unmuteHeightSquareness(p, startHeight);
                            this.selfWiden = unmuteWiden(p);
                        }));
            }
            this.selfShapeAnim.animate();
        }

        private void updateSelfColor(int target) {
            if (target == selfColorTo) return;

            selfColorFrom = lerpColor(selfColorFrom, selfColorTo, selfColorT);
            selfColorTo = target;
            selfColorT = 0.0F;
            if (this.selfColorAnim != null) HudAnimations.unregister(this.selfColorAnim);
            this.selfColorAnim = HudAnimations.register(
                new Animator().duration(SELF_COLOR_FADE_MS)
                    .curve(Interpolation.LINEAR)
                    .bounds(0.0F, 1.0F)
                    .onUpdate(v -> { this.selfColorT = (float) v; }));
            this.selfColorAnim.animate();
        }

        private void updateHudFade(Minecraft mc, long now) {
            float target;
            if (mc.currentScreen != null) {
                target = SCREEN_HIDDEN_ALPHA;
            } else if (now - lastChatAtMillis < CHAT_DIM_HOLD_MS) {
                target = CHAT_DIM_ALPHA;
            } else {
                target = 1.0F;
            }
            if (target == hudTargetAlpha) return;

            hudTargetAlpha = target;
            if (this.hudFade != null) HudAnimations.unregister(this.hudFade);
            this.hudFade = HudAnimations.register(
                new Animator().duration(HUD_FADE_MS)
                    .curve(target < this.hudAlpha ? Interpolation.QUAD_OUT : Interpolation.QUAD_IN)
                    .bounds(this.hudAlpha, target)
                    .onUpdate(v -> { this.hudAlpha = (float) v; }));
            this.hudFade.animate();
        }

        private void reconcile(VoiceClientManager clientManager, int selfY, long now) {
            buildTargets(clientManager, selfY, now);

            targetIdsScratch.clear();
            for (int i = 0, n = targetsScratch.size(); i < n; i++) {
                TargetRow target = targetsScratch.get(i);
                targetIdsScratch.add(target.uuid);

                HudRow row = rows.get(target.uuid);
                if (row == null) {
                    row = new HudRow(target.uuid, target.y);
                    rows.put(target.uuid, row);
                    row.enter();
                } else if (row.dying) {
                    row.revive();
                }
                row.label = target.label;
                row.dotColor = target.dotColor;
                row.tagState.retarget(target.groupTag);
                if (Math.round(row.targetY) != target.y) {
                    row.slideTo(target.y);
                }
            }

            for (HudRow row : rows.values()) {
                if (!row.dying && !targetIdsScratch.contains(row.uuid)) {
                    row.die();
                }
            }
        }

        private void buildTargets(VoiceClientManager clientManager, int selfY, long now) {
            PlayerVoiceSettings settings = PlayerVoiceSettings.getInstance();
            Map<UUID, String> roster = clientManager.getRosterView();

            mutedScratch.clear();
            mutedIdsScratch.clear();
            for (Map.Entry<UUID, String> entry : roster.entrySet()) {
                if (!settings.isMuted(entry.getKey())) continue;
                mutedIdsScratch.add(entry.getKey());
                mutedScratch.add(new TargetRow(entry.getKey(), entry.getValue(), "", MUTED_DOT_COLOR, 0));
            }
            if (mutedScratch.size() > 1) mutedScratch.sort(BY_LABEL_CI);

            liveIdsScratch.clear();
            VoiceSourceManager sourceManager = clientManager.getVoiceSourceManager();
            if (sourceManager != null) {
                sourceManager.collectSpeakingSourceIds(liveIdsScratch);
                for (UUID sourceId : liveIdsScratch) {
                    lastSpeakingAtMillis.put(sourceId, now);
                }
            }

            speakingScratch.clear();
            Iterator<Map.Entry<UUID, Long>> it = lastSpeakingAtMillis.entrySet()
                .iterator();
            while (it.hasNext()) {
                Map.Entry<UUID, Long> entry = it.next();
                UUID sourceId = entry.getKey();
                boolean lingering = !liveIdsScratch.contains(sourceId);
                if (now - entry.getValue() > SPEAKING_LINGER_MS || (lingering && !roster.containsKey(sourceId))) {
                    it.remove();
                    continue;
                }
                if (mutedIdsScratch.contains(sourceId)) continue;

                String label = roster.get(sourceId);
                if (label == null) label = shortId(sourceId);
                String groupName = clientManager.groupDisplayNameFor(sourceId);
                speakingScratch.add(new TargetRow(sourceId, label, groupName, SPEAKING_DOT_COLOR, 0));
            }
            if (speakingScratch.size() > 1) speakingScratch.sort(BY_LABEL_CI);

            targetsScratch.clear();
            int slot = 1;
            for (int i = 0, n = mutedScratch.size(); i < n; i++) {
                TargetRow row = mutedScratch.get(i);
                row.y = selfY - slot++ * LINE_HEIGHT;
                targetsScratch.add(row);
            }
            for (int i = 0, n = speakingScratch.size(); i < n; i++) {
                TargetRow row = speakingScratch.get(i);
                row.y = selfY - slot++ * LINE_HEIGHT;
                targetsScratch.add(row);
            }
        }

        private static String shortId(UUID sourceId) {
            return sourceId.toString()
                .substring(0, 8);
        }

        private void prune() {
            Iterator<HudRow> it = rows.values()
                .iterator();
            while (it.hasNext()) {
                HudRow row = it.next();
                if (!row.dead) continue;
                row.disposeAnimators();
                it.remove();
            }
        }

        private void clearRows() {
            for (HudRow row : rows.values()) row.disposeAnimators();
            rows.clear();
            lastSpeakingAtMillis.clear();
            if (this.hudFade != null) {
                HudAnimations.unregister(this.hudFade);
                this.hudFade = null;
            }
            this.hudAlpha = 1.0F;
            this.hudTargetAlpha = 1.0F;
            if (this.selfColorAnim != null) {
                HudAnimations.unregister(this.selfColorAnim);
                this.selfColorAnim = null;
            }
            this.selfColorFrom = IDLE_DOT_COLOR;
            this.selfColorTo = IDLE_DOT_COLOR;
            this.selfColorT = 1.0F;
            this.smoothedMicLevel = 0.0F;
            this.lastLevelFrameMillis = 0L;
            if (this.selfShapeAnim != null) {
                HudAnimations.unregister(this.selfShapeAnim);
                this.selfShapeAnim = null;
            }
            this.selfSquareness = 0.0F;
            this.selfHeightSquareness = 0.0F;
            this.selfSquarenessTarget = 0.0F;
            this.selfWiden = 0.0F;
            this.selfTagState.reset();
        }

        @Override
        public void dispose() {
            super.dispose();
            clearRows();
        }

        private static void drawRow(Minecraft mc, UUID uuid, String label, int x, int y, int dotColor, float alpha,
            HudGroupTag tagState) {
            int alphaByte = Math.round(alpha * 255.0F);
            if (alphaByte < 8) return;

            GL11.glEnable(GL11.GL_BLEND);
            GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
            GuiDraw.drawRect(
                x + (INDICATOR_WIDTH - DOT_SIZE) / 2,
                y + 1,
                DOT_SIZE,
                DOT_SIZE,
                (alphaByte << 24) | (dotColor & 0xFFFFFF));
            drawHeadAndLabel(mc, uuid, label, x, y, alpha, alphaByte, tagState);
        }

        private static void drawMeterRow(Minecraft mc, UUID uuid, String label, int x, int y, int color, float alpha,
            float pulse, float level, float squareness, float heightSquareness, float widen, HudGroupTag tagState) {
            int alphaByte = Math.round(alpha * 255.0F);
            if (alphaByte < 8) return;

            GL11.glEnable(GL11.GL_BLEND);
            GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);

            int argb = (Math.round(alpha * pulse * 255.0F) << 24) | (color & 0xFFFFFF);
            int baseline = y + 1 + DOT_SIZE;
            int barWidth = DOT_SIZE / 3;
            float midLevel = 1 + level * (DOT_SIZE + 1);
            float sideLevel = 1 + level * (DOT_SIZE - 2);
            float mid = Math.max(1.0F, midLevel + (DOT_SIZE - midLevel) * heightSquareness);
            float side = Math.max(1.0F, sideLevel + (DOT_SIZE - sideLevel) * heightSquareness);
            float barW = barWidth + widen * (SELF_WIDEN_PX / 3.0F);
            float gapNow = BAR_GAP * (1.0F - squareness);
            float stride = barW + gapNow;
            float clusterWidth = barW * 3 + gapNow * 2;
            float startX = x + (INDICATOR_WIDTH - clusterWidth) / 2.0F;
            GuiDraw.drawRect(startX, baseline - side, barW, side, argb);
            GuiDraw.drawRect(startX + stride, baseline - mid, barW, mid, argb);
            GuiDraw.drawRect(startX + stride * 2, baseline - side, barW, side, argb);
            drawHeadAndLabel(mc, uuid, label, x, y, alpha, alphaByte, tagState);
        }

        private static void drawHeadAndLabel(Minecraft mc, UUID uuid, String label, int x, int y, float alpha,
            int alphaByte, HudGroupTag tagState) {
            Platform.setupDrawTex(true);

            int headX = x + INDICATOR_WIDTH + DOT_TEXT_GAP;
            VoiceSkinIcons.draw(mc, uuid, label, headX, y, HEAD_SIZE, alpha);

            int textX = headX + HEAD_SIZE + HEAD_TEXT_GAP;
            mc.fontRenderer.drawStringWithShadow(label, textX, y, (alphaByte << 24) | TEXT_RGB);

            if (tagState != null) {
                int tagX = textX + mc.fontRenderer.getStringWidth(label) + mc.fontRenderer.getCharWidth(' ');
                tagState.draw(mc, tagX, y, alpha);
            }
        }

        private static int lerpColor(int from, int to, float t) {
            int r = Math.round(((from >> 16) & 0xFF) + (((to >> 16) & 0xFF) - ((from >> 16) & 0xFF)) * t);
            int g = Math.round(((from >> 8) & 0xFF) + (((to >> 8) & 0xFF) - ((from >> 8) & 0xFF)) * t);
            int b = Math.round((from & 0xFF) + ((to & 0xFF) - (from & 0xFF)) * t);
            return (r << 16) | (g << 8) | b;
        }
    }

    private static final class TargetRow {

        final UUID uuid;
        final String label;
        final String groupTag;
        final int dotColor;
        int y;

        TargetRow(UUID uuid, String label, String groupTag, int dotColor, int y) {
            this.uuid = uuid;
            this.label = label;
            this.groupTag = groupTag;
            this.dotColor = dotColor;
            this.y = y;
        }
    }
}
