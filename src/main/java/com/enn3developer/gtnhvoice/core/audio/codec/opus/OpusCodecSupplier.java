/*
 * Adapted from Plasmo Voice (su.plo.voice), licensed under LGPL-3.0.
 * See THIRD-PARTY-NOTICES.md for details.
 */
package com.enn3developer.gtnhvoice.core.audio.codec.opus;

import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicBoolean;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.enn3developer.gtnhvoice.core.api.audio.codec.AudioDecoder;
import com.enn3developer.gtnhvoice.core.api.audio.codec.AudioEncoder;
import com.enn3developer.gtnhvoice.core.api.audio.codec.CodecException;
import com.enn3developer.gtnhvoice.core.proto.data.audio.codec.opus.OpusMode;

/** Factory selecting native JNI Opus with sticky fallback to pure-Java Concentus. */
public final class OpusCodecSupplier {

    public static final String DISABLE_NATIVES_PROPERTY = "gtnhvoice.disableNatives";

    private static final Logger LOGGER = LogManager.getLogger(OpusCodecSupplier.class);
    private static final AtomicBoolean NATIVES_FAILED = new AtomicBoolean(false);
    private static final AtomicBoolean SELECTION_LOGGED = new AtomicBoolean(false);

    private OpusCodecSupplier() {}

    public static AudioEncoder createEncoder(int sampleRate, boolean stereo, OpusMode opusMode, int mtuSize)
        throws CodecException {
        return createWithFallback(() -> {
            NativeOpusEncoder encoder = new NativeOpusEncoder(sampleRate, stereo, opusMode, mtuSize);
            encoder.open();
            return encoder;
        }, () -> {
            JavaOpusEncoder encoder = new JavaOpusEncoder(sampleRate, stereo, opusMode, mtuSize);
            encoder.open();
            return encoder;
        });
    }

    public static AudioDecoder createDecoder(int sampleRate, boolean stereo, int frameSize) throws CodecException {
        return createWithFallback(() -> {
            NativeOpusDecoder decoder = new NativeOpusDecoder(sampleRate, stereo, frameSize);
            decoder.open();
            return decoder;
        }, () -> {
            JavaOpusDecoder decoder = new JavaOpusDecoder(sampleRate, stereo, frameSize);
            decoder.open();
            return decoder;
        });
    }

    static <T> T createWithFallback(Callable<T> nativeFactory, Callable<T> javaFactory) throws CodecException {
        boolean nativeFailedThisCall = false;

        if (!NATIVES_FAILED.get() && !Boolean.getBoolean(DISABLE_NATIVES_PROPERTY)) {
            try {
                T codec = nativeFactory.call();
                logSelectionOnce(true, false);
                return codec;
            } catch (Exception | LinkageError e) {
                NATIVES_FAILED.set(true);
                nativeFailedThisCall = true;
                LOGGER.warn("Failed to load native Opus codec, falling back to pure-Java (Concentus)", e);
            }
        }

        try {
            T codec = javaFactory.call();
            logSelectionOnce(false, nativeFailedThisCall);
            return codec;
        } catch (CodecException e) {
            throw e;
        } catch (Exception e) {
            throw new CodecException("Failed to open java opus codec", e);
        }
    }

    private static void logSelectionOnce(boolean nativeSelected, boolean nativeFailed) {
        if (!SELECTION_LOGGED.compareAndSet(false, true)) return;

        if (nativeSelected) {
            LOGGER.info("Opus codec: NATIVE (com.plasmoverse.opus)");
        } else if (nativeFailed) {
            LOGGER.info("Opus codec: pure-Java (Concentus, after native load failure)");
        } else {
            LOGGER.info("Opus codec: pure-Java (Concentus)");
        }
    }

    static void resetForTesting() {
        NATIVES_FAILED.set(false);
        SELECTION_LOGGED.set(false);
    }
}
