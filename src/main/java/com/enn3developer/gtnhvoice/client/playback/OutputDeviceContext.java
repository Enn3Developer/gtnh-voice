package com.enn3developer.gtnhvoice.client.playback;

import java.nio.IntBuffer;
import java.util.Objects;

import org.lwjgl.openal.AL;
import org.lwjgl.openal.AL10;
import org.lwjgl.openal.ALC;
import org.lwjgl.openal.ALC10;
import org.lwjgl.openal.ALCCapabilities;
import org.lwjgl.openal.ALCapabilities;
import org.lwjgl.openal.EXTEfx;
import org.lwjgl.openal.EXTThreadLocalContext;
import org.lwjgl.openal.SOFTHRTF;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

import com.enn3developer.gtnhvoice.Config;
import com.enn3developer.gtnhvoice.GtnhVoice;

import me.eigenraven.lwjgl3ify.api.Lwjgl3Aware;

/** Playback-thread-confined OpenAL ALC device/context lifecycle and HRTF/EFX setup. */
@Lwjgl3Aware
final class OutputDeviceContext {

    private long device = MemoryUtil.NULL;
    private long context = MemoryUtil.NULL;
    private ALCCapabilities alcCaps;
    private String currentDeviceName;
    private Config.HrtfMode appliedHrtfMode;
    private int contextAuxiliarySends;

    OutputDeviceContext(String initialDeviceName, Config.HrtfMode initialHrtfMode) {
        this.currentDeviceName = initialDeviceName;
        this.appliedHrtfMode = initialHrtfMode;
    }

    long deviceHandle() {
        return device;
    }

    String currentDeviceName() {
        return currentDeviceName;
    }

    Config.HrtfMode appliedHrtfMode() {
        return appliedHrtfMode;
    }

    int contextAuxiliarySends() {
        return contextAuxiliarySends;
    }

    boolean hasLiveContext() {
        return context != MemoryUtil.NULL;
    }

    void adopt(long newDevice, long newContext, String targetName) {
        this.device = newDevice;
        this.context = newContext;
        this.currentDeviceName = targetName;
    }

    void clear() {
        device = MemoryUtil.NULL;
        context = MemoryUtil.NULL;
    }

    static boolean deviceNamesEqual(String a, String b) {
        return Objects.equals(a, b);
    }

    long openDevice(String requestedDevice) {
        long dev = requestedDevice == null ? ALC10.alcOpenDevice((CharSequence) null)
            : ALC10.alcOpenDevice(requestedDevice);
        if (dev == MemoryUtil.NULL && requestedDevice != null) {
            GtnhVoice.LOG.warn(
                "[Playback] Failed to open requested output device '{}', falling back to default",
                requestedDevice);
            dev = ALC10.alcOpenDevice((CharSequence) null);
        }
        if (dev == MemoryUtil.NULL) {
            GtnhVoice.LOG.error("[Playback] Failed to open default playback device");
            return MemoryUtil.NULL;
        }

        ALCCapabilities caps = ALC.createCapabilities(dev);
        if (!caps.ALC_EXT_thread_local_context) {
            GtnhVoice.LOG.error("[Playback] ALC_EXT_thread_local_context is not supported by this OpenAL driver");
            ALC10.alcCloseDevice(dev);
            return MemoryUtil.NULL;
        }

        alcCaps = caps;
        return dev;
    }

    long createContext(long dev, Config.HrtfMode mode, int requestedAuxSends) {
        boolean hrtfSupported = alcCaps.ALC_SOFT_HRTF;
        boolean wantHrtf = mode != Config.HrtfMode.AUTO && hrtfSupported;
        boolean efxSupported = alcCaps.ALC_EXT_EFX;
        boolean wantAuxSends = requestedAuxSends > 0 && efxSupported;

        Config.HrtfMode applied = mode;
        if (mode != Config.HrtfMode.AUTO && !hrtfSupported) {
            GtnhVoice.LOG.warn(
                "[Playback] ALC_SOFT_HRTF not supported by this driver; requested {} but applying AUTO",
                mode);
            applied = Config.HrtfMode.AUTO;
        }

        long ctx;
        if (!wantHrtf && !wantAuxSends) {
            ctx = ALC10.alcCreateContext(dev, (IntBuffer) null);
        } else {
            try (MemoryStack stack = MemoryStack.stackPush()) {
                IntBuffer attribs = stack.mallocInt(5);
                if (wantHrtf) attribs.put(SOFTHRTF.ALC_HRTF_SOFT)
                    .put(mode == Config.HrtfMode.ON ? ALC10.ALC_TRUE : ALC10.ALC_FALSE);
                if (wantAuxSends) attribs.put(EXTEfx.ALC_MAX_AUXILIARY_SENDS)
                    .put(requestedAuxSends);
                attribs.put(0)
                    .flip();
                ctx = ALC10.alcCreateContext(dev, attribs);
            }
        }

        if (ctx == MemoryUtil.NULL || !AlDebug.checkAlcError(dev, "alcCreateContext")) {
            return MemoryUtil.NULL;
        }

        appliedHrtfMode = applied;
        contextAuxiliarySends = requestedAuxSends;
        GtnhVoice.LOG.debug("[Playback] HRTF requested={} applied={} supported={}", mode, applied, hrtfSupported);
        if (requestedAuxSends > 0) {
            GtnhVoice.LOG.debug(
                "[Playback] Auxiliary sends requested={} granted={} supported={}",
                requestedAuxSends,
                queryMaxAuxiliarySends(dev, efxSupported),
                efxSupported);
        }
        return ctx;
    }

    private static int queryMaxAuxiliarySends(long dev, boolean efxSupported) {
        if (!efxSupported) return -1;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer granted = stack.mallocInt(1);
            ALC10.alcGetIntegerv(dev, EXTEfx.ALC_MAX_AUXILIARY_SENDS, granted);
            return granted.get(0);
        }
    }

    boolean bindContext(long ctx) {
        if (!EXTThreadLocalContext.alcSetThreadContext(ctx)) {
            GtnhVoice.LOG.error("[Playback] alcSetThreadContext failed");
            return false;
        }

        ALCapabilities alCaps = AL.createCapabilities(alcCaps);
        AL.setCurrentThread(alCaps);
        AL10.alDistanceModel(AL10.AL_INVERSE_DISTANCE_CLAMPED);
        return true;
    }

    void teardownContext() {
        AL.setCurrentThread(null);
        EXTThreadLocalContext.alcSetThreadContext(MemoryUtil.NULL);
        if (context != MemoryUtil.NULL) {
            ALC10.alcDestroyContext(context);
            context = MemoryUtil.NULL;
        }
    }

    void closeDevice(long dev) {
        if (dev != MemoryUtil.NULL) ALC10.alcCloseDevice(dev);
    }

    void drainAlErrorAfterFailedCommand() {
        if (context == MemoryUtil.NULL) return;
        try {
            AL10.alGetError();
        } catch (Throwable ignored) {}
    }
}
