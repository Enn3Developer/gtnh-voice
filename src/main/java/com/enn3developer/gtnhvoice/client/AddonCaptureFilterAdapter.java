package com.enn3developer.gtnhvoice.client;

import java.util.concurrent.atomic.AtomicLong;

import com.enn3developer.gtnhvoice.GtnhVoice;
import com.enn3developer.gtnhvoice.api.client.ICapturePcmFilter;
import com.enn3developer.gtnhvoice.api.client.VoiceFormat;
import com.enn3developer.gtnhvoice.core.api.util.LogThrottle;

/** Isolating adapter wrapping an addon's {@link ICapturePcmFilter} for {@link CapturePcmFilterChain}. */
final class AddonCaptureFilterAdapter implements CapturePcmFilter {

    private static final long ERROR_LOG_INTERVAL_MILLIS = 1_000L;

    private final String addonName;
    private final ICapturePcmFilter delegate;
    private final AtomicLong lastErrorLogMillis = new AtomicLong();

    AddonCaptureFilterAdapter(String addonName, ICapturePcmFilter delegate) {
        this.addonName = addonName;
        this.delegate = delegate;
    }

    @Override
    public short[] process(short[] frame) {
        try {
            short[] processed = delegate.process(frame);
            if (processed != null && processed.length == VoiceFormat.FRAME_SAMPLES) return processed;
            logFailure("returned " + describeBadOutput(processed), null);
        } catch (Throwable t) {
            logFailure("threw", t);
        }
        return frame;
    }

    private static String describeBadOutput(short[] processed) {
        return processed == null ? "null" : processed.length + " samples instead of " + VoiceFormat.FRAME_SAMPLES;
    }

    private void logFailure(String what, Throwable cause) {
        if (!LogThrottle.shouldLog(lastErrorLogMillis, ERROR_LOG_INTERVAL_MILLIS)) return;
        GtnhVoice.LOG
            .error("[Voice] Addon '{}' capture filter {}; frame passed through unchanged", addonName, what, cause);
    }

    @Override
    public String toString() {
        return "AddonCaptureFilterAdapter[" + addonName + "]";
    }
}
