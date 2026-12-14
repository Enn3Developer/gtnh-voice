package com.enn3developer.gtnhvoice.client.playback;

import java.util.concurrent.atomic.AtomicLong;

import com.enn3developer.gtnhvoice.GtnhVoice;
import com.enn3developer.gtnhvoice.api.client.IPlaybackFrame;
import com.enn3developer.gtnhvoice.api.client.IPlaybackFrameFilter;
import com.enn3developer.gtnhvoice.api.client.VoiceFormat;
import com.enn3developer.gtnhvoice.core.api.util.LogThrottle;

/** Isolating adapter wrapping an addon's {@link IPlaybackFrameFilter}. */
final class AddonFilterAdapter implements PlaybackPcmFilter {

    private static final long ERROR_LOG_INTERVAL_MILLIS = 1_000L;

    private final String addonName;
    private final IPlaybackFrameFilter delegate;
    private final AtomicLong lastErrorLogMillis = new AtomicLong();

    AddonFilterAdapter(String addonName, IPlaybackFrameFilter delegate) {
        this.addonName = addonName;
        this.delegate = delegate;
    }

    @Override
    public short[] process(IPlaybackFrame frame, short[] pcm) {
        try {
            short[] processed = delegate.process(frame, pcm);
            if (processed != null && processed.length == VoiceFormat.FRAME_SAMPLES) return processed;
            logFailure("returned " + describeBadOutput(processed), null);
        } catch (Throwable t) {
            logFailure("threw", t);
        }
        return pcm;
    }

    private static String describeBadOutput(short[] processed) {
        return processed == null ? "null" : processed.length + " samples instead of " + VoiceFormat.FRAME_SAMPLES;
    }

    private void logFailure(String what, Throwable cause) {
        if (!LogThrottle.shouldLog(lastErrorLogMillis, ERROR_LOG_INTERVAL_MILLIS)) return;
        GtnhVoice.LOG
            .error("[Playback] Addon '{}' playback filter {}; frame passed through unchanged", addonName, what, cause);
    }

    @Override
    public String toString() {
        return "AddonFilterAdapter[" + addonName + "]";
    }
}
