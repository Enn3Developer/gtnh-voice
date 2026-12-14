package com.enn3developer.gtnhvoice;

import java.io.File;

import net.minecraftforge.common.config.Configuration;

import com.enn3developer.gtnhvoice.client.PlayerVoiceSettings;
import com.enn3developer.gtnhvoice.core.proto.data.audio.codec.opus.OpusMode;

public class Config {

    private static final String CATEGORY_VOICE = "voice";
    private static final String PROPERTY_PLAYER_OVERRIDES = "playerOverrides";

    private static Configuration configuration;

    public static int udpPort = 25566;
    public static volatile int distance = 48;
    public static volatile int maxDistance = 128;
    public static String opusMode = OpusMode.VOIP.name();
    public static int frameSize = 960;
    public static int sampleRate = 48_000;
    public static boolean debugForceProtocolMismatch = false;

    public enum ActivationMode {
        VOICE_ACTIVATION,
        PUSH_TO_TALK
    }

    public static String activationMode = ActivationMode.VOICE_ACTIVATION.name();
    public static double vaThresholdDb = -40.0;
    public static int vaHangoverMs = 250;
    public static boolean denoiseEnabled = true;
    public static boolean hudEnabled = true;

    public enum HrtfMode {
        AUTO,
        ON,
        OFF
    }

    public static String inputDevice = "";
    public static String outputDevice = "";
    public static String hrtfMode = HrtfMode.AUTO.name();
    public static int outputVolume = 100;
    public static int micGain = 100;

    public static void synchronizeConfiguration(File configFile) {
        configuration = new Configuration(configFile);

        udpPort = configuration.getInt(
            "udpPort",
            CATEGORY_VOICE,
            udpPort,
            1,
            65535,
            "UDP port the server binds for voice sessions. Default 25566.");
        distance = configuration.getInt(
            "distance",
            CATEGORY_VOICE,
            distance,
            1,
            512,
            "Proximity voice distance in blocks.");
        maxDistance = configuration.getInt(
            "maxDistance",
            CATEGORY_VOICE,
            maxDistance,
            1,
            1024,
            "Hard server-side proximity cutoff in blocks (effective range is min(distance, maxDistance)).");
        opusMode = configuration
            .getString("opusMode", CATEGORY_VOICE, opusMode, "Opus encoder mode: VOIP, AUDIO, or RESTRICTED_LOWDELAY.");
        frameSize = configuration
            .getInt("frameSize", CATEGORY_VOICE, frameSize, 120, 5760, "Opus frame size in samples per channel.");
        sampleRate = configuration
            .getInt("sampleRate", CATEGORY_VOICE, sampleRate, 8000, 48_000, "Opus sample rate in Hz.");
        debugForceProtocolMismatch = configuration.getBoolean(
            "debugForceProtocolMismatch",
            CATEGORY_VOICE,
            debugForceProtocolMismatch,
            "DEBUG: client claims protocolVersion+1 in ClientHello to test ServerReject.");
        activationMode = configuration.getString(
            "activationMode",
            CATEGORY_VOICE,
            activationMode,
            "Client-side mic activation mode: VOICE_ACTIVATION or PUSH_TO_TALK.");
        vaThresholdDb = configuration.getFloat(
            "vaThresholdDb",
            CATEGORY_VOICE,
            (float) vaThresholdDb,
            -60F,
            0F,
            "VOICE_ACTIVATION threshold in dB (-60..0).");
        vaHangoverMs = configuration.getInt(
            "vaHangoverMs",
            CATEGORY_VOICE,
            vaHangoverMs,
            0,
            2000,
            "VOICE_ACTIVATION hangover duration in milliseconds.");
        denoiseEnabled = configuration.getBoolean(
            "denoiseEnabled",
            CATEGORY_VOICE,
            denoiseEnabled,
            "Apply RNNoise noise suppression to captured mic audio when available.");
        hudEnabled = configuration.getBoolean(
            "hudEnabled",
            CATEGORY_VOICE,
            hudEnabled,
            "Show the who's-talking HUD overlay.");
        inputDevice = configuration.getString(
            "inputDevice",
            CATEGORY_VOICE,
            inputDevice,
            "Preferred OpenAL capture device name, or empty for system default.");
        outputDevice = configuration.getString(
            "outputDevice",
            CATEGORY_VOICE,
            outputDevice,
            "Preferred OpenAL playback device name, or empty for system default.");
        hrtfMode = configuration.getString(
            "hrtfMode",
            CATEGORY_VOICE,
            hrtfMode,
            "HRTF mode for 3D voice playback: AUTO, ON, or OFF.");
        outputVolume = configuration.getInt(
            "outputVolume",
            CATEGORY_VOICE,
            outputVolume,
            0,
            100,
            "Master volume for incoming voice audio in percent (0-100).");
        micGain = configuration.getInt(
            "micGain",
            CATEGORY_VOICE,
            micGain,
            0,
            200,
            "Captured microphone gain in percent (0-200, 100=untouched).");
        String[] playerOverrides = configuration.getStringList(
            PROPERTY_PLAYER_OVERRIDES,
            CATEGORY_VOICE,
            new String[0],
            "Per-player volume/mute overrides ('<uuid>,<volume 0.0-2.0>,<muted true/false>'). Managed by GUI.");
        PlayerVoiceSettings.getInstance()
            .loadOverrides(playerOverrides);

        if (configuration.hasChanged()) {
            configuration.save();
        }
    }

    public static void save() {
        if (configuration == null) return;

        configuration.get(CATEGORY_VOICE, "activationMode", ActivationMode.VOICE_ACTIVATION.name())
            .set(activationMode);
        configuration.get(CATEGORY_VOICE, "vaThresholdDb", Double.toString(-40.0))
            .set(vaThresholdDb);
        configuration.get(CATEGORY_VOICE, "vaHangoverMs", 250)
            .set(vaHangoverMs);
        configuration.get(CATEGORY_VOICE, "denoiseEnabled", true)
            .set(denoiseEnabled);
        configuration.get(CATEGORY_VOICE, "hudEnabled", true)
            .set(hudEnabled);
        configuration.get(CATEGORY_VOICE, "inputDevice", "")
            .set(inputDevice);
        configuration.get(CATEGORY_VOICE, "outputDevice", "")
            .set(outputDevice);
        configuration.get(CATEGORY_VOICE, "hrtfMode", HrtfMode.AUTO.name())
            .set(hrtfMode);
        configuration.get(CATEGORY_VOICE, "outputVolume", 100)
            .set(outputVolume);
        configuration.get(CATEGORY_VOICE, "micGain", 100)
            .set(micGain);
        configuration.get(CATEGORY_VOICE, PROPERTY_PLAYER_OVERRIDES, new String[0])
            .set(
                PlayerVoiceSettings.getInstance()
                    .exportOverrides());
        configuration.save();
    }

    public static int proximityRange() {
        return Math.min(distance, maxDistance);
    }

    public static String getInputDeviceOrNull() {
        return inputDevice == null || inputDevice.isEmpty() ? null : inputDevice;
    }

    public static String getOutputDeviceOrNull() {
        return outputDevice == null || outputDevice.isEmpty() ? null : outputDevice;
    }

    public static HrtfMode getHrtfMode() {
        return parseEnum(HrtfMode.class, hrtfMode, HrtfMode.AUTO, "voice.hrtfMode");
    }

    public static OpusMode getOpusMode() {
        return parseEnum(OpusMode.class, opusMode, OpusMode.VOIP, "voice.opusMode");
    }

    public static ActivationMode getActivationMode() {
        return parseEnum(
            ActivationMode.class,
            activationMode,
            ActivationMode.VOICE_ACTIVATION,
            "voice.activationMode");
    }

    private static <E extends Enum<E>> E parseEnum(Class<E> type, String value, E fallback, String key) {
        try {
            return Enum.valueOf(type, value);
        } catch (IllegalArgumentException e) {
            GtnhVoice.LOG.warn("Invalid {} '{}' in config, falling back to {}", key, value, fallback);
            return fallback;
        }
    }
}
