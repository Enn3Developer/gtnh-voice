package com.enn3developer.gtnhvoice.client.audio;

import java.util.Collections;
import java.util.List;

import org.lwjgl.openal.ALC10;
import org.lwjgl.openal.ALC11;
import org.lwjgl.openal.ALUtil;

import me.eigenraven.lwjgl3ify.api.Lwjgl3Aware;

/** Thread-safe OpenAL ALC device enumeration helpers. */
@Lwjgl3Aware
public final class AudioDeviceUtil {

    private AudioDeviceUtil() {}

    public static List<String> listInputDevices() {
        List<String> devices = ALUtil.getStringList(0L, ALC11.ALC_CAPTURE_DEVICE_SPECIFIER);
        return devices == null ? Collections.emptyList() : devices;
    }

    public static List<String> listOutputDevices() {
        List<String> devices = ALUtil.getStringList(0L, ALC11.ALC_ALL_DEVICES_SPECIFIER);
        if (devices == null || devices.isEmpty()) {
            devices = ALUtil.getStringList(0L, ALC10.ALC_DEVICE_SPECIFIER);
        }
        return devices == null ? Collections.emptyList() : devices;
    }

    public static String defaultInputDevice() {
        return ALC10.alcGetString(0L, ALC11.ALC_CAPTURE_DEFAULT_DEVICE_SPECIFIER);
    }
}
