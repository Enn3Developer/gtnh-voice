package com.enn3developer.gtnhvoice.client.audio;

import java.util.List;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import com.enn3developer.gtnhvoice.Config;
import com.enn3developer.gtnhvoice.GtnhVoice;
import com.enn3developer.gtnhvoice.client.VoiceClientManager;
import com.enn3developer.gtnhvoice.client.capture.CaptureManager;
import com.enn3developer.gtnhvoice.client.playback.PlaybackManager;
import com.enn3developer.gtnhvoice.client.source.VoiceSourceManager;

/** Persists and live-hotswaps client input/output devices and HRTF mode. */
public final class AudioDeviceController {

    private static final AudioDeviceController INSTANCE = new AudioDeviceController();

    private volatile CaptureManager captureManager;

    public static AudioDeviceController getInstance() {
        return INSTANCE;
    }

    private AudioDeviceController() {}

    public void bindCaptureManager(@NotNull CaptureManager captureManager) {
        this.captureManager = captureManager;
    }

    public List<String> listInputDevices() {
        return AudioDeviceUtil.listInputDevices();
    }

    public List<String> listOutputDevices() {
        return AudioDeviceUtil.listOutputDevices();
    }

    public @Nullable String getInputDevice() {
        return Config.getInputDeviceOrNull();
    }

    public @Nullable String getOutputDevice() {
        return Config.getOutputDeviceOrNull();
    }

    public Config.HrtfMode getHrtfMode() {
        return Config.getHrtfMode();
    }

    public void setInputDevice(@Nullable String deviceName) {
        Config.inputDevice = deviceName == null ? "" : deviceName;
        Config.save();

        CaptureManager manager = captureManager;
        if (manager != null) {
            manager.setInputDevice(deviceName);
        }
        GtnhVoice.LOG.info("[AudioDevice] Input device set to {}", deviceName == null ? "<default>" : deviceName);
    }

    public void setOutputDevice(@Nullable String deviceName) {
        Config.outputDevice = deviceName == null ? "" : deviceName;
        Config.save();

        PlaybackManager playbackManager = currentPlaybackManager();
        if (playbackManager != null) {
            playbackManager.rebuildOutput(deviceName, Config.getHrtfMode());
        }
        GtnhVoice.LOG.info("[AudioDevice] Output device set to {}", deviceName == null ? "<default>" : deviceName);
    }

    public void setHrtfMode(@NotNull Config.HrtfMode mode) {
        Config.hrtfMode = mode.name();
        Config.save();

        PlaybackManager playbackManager = currentPlaybackManager();
        if (playbackManager != null) {
            playbackManager.rebuildOutput(Config.getOutputDeviceOrNull(), mode);
        }
        GtnhVoice.LOG.info("[AudioDevice] HRTF mode set to {}", mode);
    }

    private @Nullable PlaybackManager currentPlaybackManager() {
        VoiceSourceManager sourceManager = VoiceClientManager.getInstance()
            .getVoiceSourceManager();
        return sourceManager == null ? null : sourceManager.getPlaybackManager();
    }
}
