/*
 * Adapted from Plasmo Voice (su.plo.voice), licensed under LGPL-3.0.
 * See THIRD-PARTY-NOTICES.md for details.
 */
package com.enn3developer.gtnhvoice.core.audio.filter.rnnoise;

import com.enn3developer.gtnhvoice.core.api.audio.codec.CodecException;
import com.plasmoverse.rnnoise.Denoise;
import com.plasmoverse.rnnoise.DenoiseException;

/**
 * Wraps Plasmo's native (JNI) RNNoise denoiser binding. Single-threaded (capture thread only): reuses a
 * float scratch buffer and writes denoised samples back into the input array in-place.
 */
public final class NoiseSuppressionFilter implements AutoCloseable {

    private final Denoise denoise;
    private float[] floatScratch;

    NoiseSuppressionFilter(Denoise denoise) {
        this.denoise = denoise;
    }

    /** Denoises {@code samples} in-place and returns it. */
    public short[] process(short[] samples) throws CodecException {
        int len = samples.length;
        float[] floats = floatScratch;
        if (floats == null || floats.length != len) {
            floats = new float[len];
            floatScratch = floats;
        }
        for (int i = 0; i < len; i++) {
            floats[i] = samples[i];
        }

        try {
            float[] denoised = denoise.process(floats);
            for (int i = 0; i < len; i++) {
                float clamped = Math.max((float) Short.MIN_VALUE, Math.min((float) Short.MAX_VALUE, denoised[i]));
                samples[i] = (short) clamped;
            }
            return samples;
        } catch (DenoiseException e) {
            throw new CodecException("Failed to denoise captured audio", e);
        }
    }

    @Override
    public void close() {
        denoise.close();
    }
}
