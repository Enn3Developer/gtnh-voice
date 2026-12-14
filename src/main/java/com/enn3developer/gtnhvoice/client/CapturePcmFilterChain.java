package com.enn3developer.gtnhvoice.client;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

import com.enn3developer.gtnhvoice.GtnhVoice;
import com.enn3developer.gtnhvoice.api.client.VoiceFormat;
import com.enn3developer.gtnhvoice.core.api.util.LogThrottle;

/** Ordered registry of {@link CapturePcmFilter}s applied to outgoing mic PCM frames. */
final class CapturePcmFilterChain {

    private static final long FILTER_ERROR_LOG_INTERVAL_MILLIS = 1_000L;

    private final List<CapturePcmFilter> filters = new CopyOnWriteArrayList<>();
    private final AtomicLong lastFilterErrorLogMillis = new AtomicLong();

    void add(CapturePcmFilter filter) {
        filters.add(Objects.requireNonNull(filter, "filter"));
    }

    void remove(CapturePcmFilter filter) {
        filters.remove(filter);
    }

    short[] apply(short[] frame) {
        if (filters.isEmpty()) return frame;

        for (CapturePcmFilter filter : filters) {
            try {
                short[] processed = filter.process(frame);
                if (processed != null && processed.length == VoiceFormat.FRAME_SAMPLES) {
                    frame = processed;
                    continue;
                }
                logFilterFailure(filter, "returned " + describeBadOutput(processed), null);
            } catch (Throwable t) {
                logFilterFailure(filter, "threw", t);
            }
        }
        return frame;
    }

    private static String describeBadOutput(short[] processed) {
        return processed == null ? "null" : processed.length + " samples instead of " + VoiceFormat.FRAME_SAMPLES;
    }

    private void logFilterFailure(CapturePcmFilter filter, String what, Throwable cause) {
        if (!LogThrottle.shouldLog(lastFilterErrorLogMillis, FILTER_ERROR_LOG_INTERVAL_MILLIS)) return;
        GtnhVoice.LOG.error("[Voice] Capture PCM filter {} {}; skipped for this frame", filter, what, cause);
    }
}
