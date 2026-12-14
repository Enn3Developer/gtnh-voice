package com.enn3developer.gtnhvoice.client.gui;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.DoubleConsumer;
import java.util.function.DoubleSupplier;
import java.util.function.Supplier;

import net.minecraft.client.Minecraft;
import net.minecraft.util.EnumChatFormatting;

import org.jetbrains.annotations.NotNull;

import com.cleanroommc.modularui.api.drawable.IKey;
import com.cleanroommc.modularui.api.widget.IWidget;
import com.cleanroommc.modularui.screen.CustomModularScreen;
import com.cleanroommc.modularui.screen.ModularPanel;
import com.cleanroommc.modularui.screen.viewport.ModularGuiContext;
import com.cleanroommc.modularui.theme.WidgetThemeEntry;
import com.cleanroommc.modularui.utils.Alignment;
import com.cleanroommc.modularui.utils.BooleanConsumer;
import com.cleanroommc.modularui.value.BoolValue;
import com.cleanroommc.modularui.value.DoubleValue;
import com.cleanroommc.modularui.widget.Widget;
import com.cleanroommc.modularui.widgets.ButtonWidget;
import com.cleanroommc.modularui.widgets.ListWidget;
import com.cleanroommc.modularui.widgets.PageButton;
import com.cleanroommc.modularui.widgets.PagedWidget;
import com.cleanroommc.modularui.widgets.TextWidget;
import com.cleanroommc.modularui.widgets.ToggleButton;
import com.cleanroommc.modularui.widgets.layout.Flow;
import com.enn3developer.gtnhvoice.Config;
import com.enn3developer.gtnhvoice.GtnhVoice;
import com.enn3developer.gtnhvoice.api.client.IVoiceAddon;
import com.enn3developer.gtnhvoice.client.PlayerVoiceController;
import com.enn3developer.gtnhvoice.client.VoiceClientManager;
import com.enn3developer.gtnhvoice.client.VoiceSkinIcons;
import com.enn3developer.gtnhvoice.client.api.ClientApiBackend;
import com.enn3developer.gtnhvoice.client.audio.AudioDeviceController;

/** Tabbed ModularUI2 client voice settings screen (Output, Input + mic monitor, Addons). */
public class VoiceSettingsScreen extends CustomModularScreen {

    private static final int ROW_HEIGHT = 16;
    private static final int LABEL_WIDTH = 85;
    private static final int VALUE_WIDTH = 50;
    private static final int HEAD_SIZE = 12;
    private static final int NAME_WIDTH = 80;
    private static final int MUTE_WIDTH = 50;
    private static final int STATUS_OK_COLOR = 0xFF55FF55;
    private static final int STATUS_BAD_COLOR = 0xFFFF5555;

    private static final int OUTPUT_TAB = 0;
    private static final int INPUT_TAB = 1;
    private static final int ADDONS_TAB = 2;

    public VoiceSettingsScreen() {
        super(GtnhVoice.MODID);
    }

    @Override
    public @NotNull ModularPanel buildUI(ModularGuiContext context) {
        AudioDeviceController controller = AudioDeviceController.getInstance();
        List<String> inputDevices = withDefaultOption(controller.listInputDevices());
        List<String> outputDevices = withDefaultOption(controller.listOutputDevices());

        PagedWidget.Controller tabController = new PagedWidget.Controller();

        return ModularPanel.defaultPanel("voice_settings")
            .width(340)
            .heightRel(0.85f)
            .child(
                Flow.column()
                    .sizeRel(1f)
                    .padding(7)
                    .childPadding(5)
                    .crossAxisAlignment(Alignment.CrossAxis.CENTER)
                    .child(
                        new TextWidget<>(IKey.dynamic(VoiceSettingsScreen::sessionStatus)).widthRel(1f)
                            .height(10)
                            .color(() -> sessionActive() ? STATUS_OK_COLOR : STATUS_BAD_COLOR)
                            .textAlign(Alignment.Center))
                    .child(
                        Flow.row()
                            .widthRel(1f)
                            .height(ROW_HEIGHT)
                            .child(tabButton(OUTPUT_TAB, "Output", tabController))
                            .child(tabButton(INPUT_TAB, "Input", tabController))
                            .child(tabButton(ADDONS_TAB, "Addons", tabController)))
                    .child(
                        new PagedWidget<>().widthRel(1f)
                            .expanded()
                            .controller(tabController)
                            .onPageChange(
                                page -> VoiceClientManager.getInstance()
                                    .setMicMonitorActive(page == INPUT_TAB))
                            .addPage(outputPage(controller, outputDevices))
                            .addPage(inputPage(controller, inputDevices))
                            .addPage(addonsPage()))
                    .child(
                        new ButtonWidget<>().size(120, ROW_HEIGHT)
                            .overlay(IKey.str("Done"))
                            .onMousePressed(mouseButton -> {
                                close(true);
                                return true;
                            })));
    }

    private static String sessionStatus() {
        return sessionActive() ? "Voice session is active" : "Voice session is inactive";
    }

    private static boolean sessionActive() {
        return VoiceClientManager.getInstance()
            .isSessionActive();
    }

    private static IWidget tabButton(int index, String label, PagedWidget.Controller tabController) {
        return new PageButton(index, tabController).expanded()
            .height(ROW_HEIGHT)
            .overlay(IKey.str(label));
    }

    private static IWidget outputPage(AudioDeviceController controller, List<String> outputDevices) {
        ListWidget<IWidget, ?> list = GuiWidgets.spacedList();
        list.child(sliderRow("Volume", 0, 100, () -> Config.outputVolume, value -> {
            Config.outputVolume = (int) Math.round(value);
            VoiceClientManager.getInstance()
                .applyOutputVolume();
        }, () -> Config.outputVolume + "%"));
        list.child(
            buttonRow(
                () -> "Output Device: " + deviceDisplayName(controller.getOutputDevice()),
                () -> controller.setOutputDevice(nextOption(outputDevices, controller.getOutputDevice()))));
        list.child(buttonRow(() -> "HRTF: " + controller.getHrtfMode(), () -> {
            Config.HrtfMode[] modes = Config.HrtfMode.values();
            controller.setHrtfMode(
                modes[(controller.getHrtfMode()
                    .ordinal() + 1) % modes.length]);
        }));
        list.child(
            new TextWidget<>(IKey.str("Players")).widthRel(1f)
                .height(ROW_HEIGHT)
                .textAlign(Alignment.Center));
        appendPlayerRows(list);
        return list.sizeRel(1f);
    }

    private static IWidget inputPage(AudioDeviceController controller, List<String> inputDevices) {
        ListWidget<IWidget, ?> list = GuiWidgets.spacedList();
        list.child(buttonRow(VoiceSettingsScreen::activationModeLabel, VoiceSettingsScreen::cycleActivationMode));
        list.child(
            sliderRow(
                "Mic Gain",
                0,
                200,
                () -> Config.micGain,
                value -> Config.micGain = (int) Math.round(value),
                () -> Config.micGain + "%"));
        list.child(
            sliderRow(
                "VA Threshold",
                -60,
                0,
                () -> Config.vaThresholdDb,
                value -> Config.vaThresholdDb = value,
                () -> Math.round(Config.vaThresholdDb) + " dB"));
        list.child(toggleRow("Denoise", () -> Config.denoiseEnabled, enabled -> {
            Config.denoiseEnabled = enabled;
            Config.save();
            GtnhVoice.LOG.debug("[VoiceSettings] Denoise enabled set to {}", enabled);
        }));
        list.child(
            buttonRow(
                () -> "Input Device: " + deviceDisplayName(controller.getInputDevice()),
                () -> controller.setInputDevice(nextOption(inputDevices, controller.getInputDevice()))));
        return list.sizeRel(1f);
    }

    private static IWidget addonsPage() {
        List<IVoiceAddon> addons = ClientApiBackend.getInstance()
            .addonsView();
        if (addons.isEmpty()) {
            return new TextWidget<>(IKey.str("No addons registered")).sizeRel(1f)
                .textAlign(Alignment.Center);
        }

        ListWidget<IWidget, ?> list = GuiWidgets.spacedList();
        for (IVoiceAddon addon : addons) {
            list.child(addonRow(addon));
        }
        return list.sizeRel(1f);
    }

    private static IWidget addonRow(IVoiceAddon addon) {
        Flow row = Flow.column()
            .widthRel(1f)
            .coverChildrenHeight()
            .childPadding(2)
            .crossAxisAlignment(Alignment.CrossAxis.START)
            .child(
                new TextWidget<>(IKey.str(addon.name())).widthRel(1f)
                    .style(EnumChatFormatting.BOLD)
                    .textAlign(Alignment.CenterLeft));
        addon.description()
            .ifPresent(
                description -> row.child(
                    new TextWidget<>(IKey.str(description)).widthRel(1f)
                        .textAlign(Alignment.TopLeft)));
        return row;
    }

    private static void appendPlayerRows(ListWidget<IWidget, ?> list) {
        UUID selfUuid = Minecraft.getMinecraft().thePlayer.getGameProfile()
            .getId();
        List<Map.Entry<UUID, String>> online = new ArrayList<>(
            VoiceClientManager.getInstance()
                .getRosterView()
                .entrySet());
        online.removeIf(
            entry -> entry.getKey()
                .equals(selfUuid));
        online.sort((a, b) -> String.CASE_INSENSITIVE_ORDER.compare(a.getValue(), b.getValue()));

        if (online.isEmpty()) {
            list.child(
                new TextWidget<>(IKey.str("No other players in voice chat")).widthRel(1f)
                    .height(ROW_HEIGHT)
                    .textAlign(Alignment.Center));
            return;
        }

        for (Map.Entry<UUID, String> entry : online) {
            list.child(playerRow(entry.getKey(), entry.getValue()));
        }
    }

    private static IWidget playerRow(UUID uuid, String name) {
        PlayerVoiceController controller = PlayerVoiceController.getInstance();
        return Flow.row()
            .widthRel(1f)
            .height(ROW_HEIGHT)
            .childPadding(4)
            .crossAxisAlignment(Alignment.CrossAxis.CENTER)
            .child(new PlayerHeadWidget(uuid, name).size(HEAD_SIZE))
            .child(
                new TextWidget<>(
                    IKey.str(
                        Minecraft.getMinecraft().fontRenderer.trimStringToWidth(name, NAME_WIDTH - 2)))
                            .width(NAME_WIDTH)
                            .textAlign(Alignment.CenterLeft))
            .child(
                GuiWidgets.flatSlider()
                    .value(
                        new DoubleValue.Dynamic(
                            () -> controller.getVolume(uuid) * 100.0,
                            value -> controller.setVolume(uuid, (float) (value / 100.0))))
                    .bounds(0, 200)
                    .expanded())
            .child(
                new TextWidget<>(IKey.dynamic(() -> Math.round(controller.getVolume(uuid) * 100) + "%"))
                    .width(VALUE_WIDTH - 15)
                    .textAlign(Alignment.CenterRight))
            .child(
                new ToggleButton().size(MUTE_WIDTH, ROW_HEIGHT)
                    .value(new BoolValue.Dynamic(() -> controller.isMuted(uuid), muted -> {
                        controller.setMuted(uuid, muted);
                        GtnhVoice.LOG.debug("[PlayerVoice] {} muted set to {}", uuid, muted);
                    }))
                    .overlay(IKey.dynamic(() -> controller.isMuted(uuid) ? "Unmute" : "Mute")));
    }

    private static IWidget buttonRow(Supplier<String> label, Runnable onClick) {
        return new ButtonWidget<>().widthRel(1f)
            .height(ROW_HEIGHT)
            .overlay(IKey.dynamic(label))
            .onMousePressed(mouseButton -> {
                onClick.run();
                return true;
            });
    }

    private static IWidget toggleRow(String label, BooleanSupplier getter, BooleanConsumer setter) {
        return new ToggleButton().widthRel(1f)
            .height(ROW_HEIGHT)
            .value(new BoolValue.Dynamic(getter, setter))
            .overlay(IKey.dynamic(() -> label + ": " + (getter.getAsBoolean() ? "ON" : "OFF")));
    }

    private static IWidget sliderRow(String label, double min, double max, DoubleSupplier getter, DoubleConsumer setter,
        Supplier<String> valueLabel) {
        return Flow.row()
            .widthRel(1f)
            .height(ROW_HEIGHT)
            .childPadding(4)
            .crossAxisAlignment(Alignment.CrossAxis.CENTER)
            .child(
                new TextWidget<>(IKey.str(label)).width(LABEL_WIDTH)
                    .textAlign(Alignment.CenterLeft))
            .child(
                GuiWidgets.flatSlider()
                    .value(new DoubleValue.Dynamic(getter, setter))
                    .bounds(min, max)
                    .expanded())
            .child(
                new TextWidget<>(IKey.dynamic(valueLabel)).width(VALUE_WIDTH)
                    .textAlign(Alignment.CenterRight));
    }

    private static void cycleActivationMode() {
        Config.ActivationMode next = Config.getActivationMode() == Config.ActivationMode.VOICE_ACTIVATION
            ? Config.ActivationMode.PUSH_TO_TALK
            : Config.ActivationMode.VOICE_ACTIVATION;
        Config.activationMode = next.name();
        Config.save();
        GtnhVoice.LOG.debug("[VoiceSettings] Activation mode set to {}", next);
    }

    @Override
    public void onClose() {
        super.onClose();
        VoiceClientManager.getInstance()
            .setMicMonitorActive(false);
        Config.save();
        GtnhVoice.LOG.debug(
            "[VoiceSettings] Saved: volume {}%, mic gain {}%, VA threshold {} dB",
            Config.outputVolume,
            Config.micGain,
            Math.round(Config.vaThresholdDb));
    }

    private static String activationModeLabel() {
        Config.ActivationMode mode = Config.getActivationMode();
        return "Activation Mode: "
            + (mode == Config.ActivationMode.VOICE_ACTIVATION ? "Voice Activation" : "Push To Talk");
    }

    private static String deviceDisplayName(String device) {
        return device == null ? "System Default" : device;
    }

    private static List<String> withDefaultOption(List<String> devices) {
        List<String> options = new ArrayList<>(devices.size() + 1);
        options.add(null);
        options.addAll(devices);
        return options;
    }

    private static String nextOption(List<String> options, String current) {
        int index = options.indexOf(current);
        int nextIndex = (index < 0 ? 0 : index + 1) % options.size();
        return options.get(nextIndex);
    }

    private static final class PlayerHeadWidget extends Widget<PlayerHeadWidget> {

        private final UUID uuid;
        private final String name;

        PlayerHeadWidget(UUID uuid, String name) {
            this.uuid = uuid;
            this.name = name;
        }

        @Override
        public void draw(ModularGuiContext context, WidgetThemeEntry<?> widgetTheme) {
            VoiceSkinIcons.draw(Minecraft.getMinecraft(), uuid, name, 0, 0, HEAD_SIZE);
        }
    }
}
