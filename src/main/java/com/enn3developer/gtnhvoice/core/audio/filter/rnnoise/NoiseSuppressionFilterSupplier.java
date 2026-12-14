/*
 * Adapted from Plasmo Voice (su.plo.voice), licensed under LGPL-3.0.
 * See THIRD-PARTY-NOTICES.md for details.
 */
package com.enn3developer.gtnhvoice.core.audio.filter.rnnoise;

import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicBoolean;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.plasmoverse.rnnoise.Denoise;

/** Guarded factory for native RNNoise denoising with sticky fallback on load failure. */
public final class NoiseSuppressionFilterSupplier {

    public static final String DISABLE_NATIVES_PROPERTY = "gtnhvoice.disableRnnoise";

    private static final Logger LOGGER = LogManager.getLogger(NoiseSuppressionFilterSupplier.class);
    private static final AtomicBoolean NATIVES_FAILED = new AtomicBoolean(false);
    private static final AtomicBoolean SELECTION_LOGGED = new AtomicBoolean(false);

    private NoiseSuppressionFilterSupplier() {}

    public static Optional<NoiseSuppressionFilter> create(boolean enabledByConfig) {
        return create(enabledByConfig, Denoise::create);
    }

    static Optional<NoiseSuppressionFilter> create(boolean enabledByConfig, Callable<Denoise> nativeFactory) {
        if (!enabledByConfig) {
            logSelectionOnce(false, "disabled in config");
            return Optional.empty();
        }
        if (Boolean.getBoolean(DISABLE_NATIVES_PROPERTY)) {
            logSelectionOnce(false, "disabled via -D" + DISABLE_NATIVES_PROPERTY);
            return Optional.empty();
        }
        if (NATIVES_FAILED.get()) {
            logSelectionOnce(false, "native RNNoise previously failed to load");
            return Optional.empty();
        }

        try {
            Denoise denoise = nativeFactory.call();
            logSelectionOnce(true, null);
            return Optional.of(new NoiseSuppressionFilter(denoise));
        } catch (Exception | LinkageError e) {
            NATIVES_FAILED.set(true);
            LOGGER.warn("Failed to load native RNNoise denoiser; noise suppression disabled", e);
            logSelectionOnce(false, "native load failed");
            return Optional.empty();
        }
    }

    private static void logSelectionOnce(boolean active, String skippedReason) {
        if (!SELECTION_LOGGED.compareAndSet(false, true)) return;

        if (active) {
            LOGGER.info("RNNoise denoising: ACTIVE (native com.plasmoverse.rnnoise)");
        } else {
            LOGGER.info("RNNoise denoising: SKIPPED ({})", skippedReason);
        }
    }

    static void resetForTesting() {
        NATIVES_FAILED.set(false);
        SELECTION_LOGGED.set(false);
    }
}
