package com.enn3developer.gtnhvoice.client.api;

import com.enn3developer.gtnhvoice.api.client.ICapturePcmFilter;
import com.enn3developer.gtnhvoice.api.client.IPlaybackFrameFilter;

/** Runtime enable/disable flag shared across all filters in one registration bundle. */
final class FilterGate {

    private volatile boolean enabled;

    FilterGate(boolean enabled) {
        this.enabled = enabled;
    }

    boolean isEnabled() {
        return enabled;
    }

    void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    ICapturePcmFilter wrap(ICapturePcmFilter delegate) {
        return frame -> enabled ? delegate.process(frame) : frame;
    }

    IPlaybackFrameFilter wrap(IPlaybackFrameFilter delegate) {
        return (frame, pcm) -> enabled ? delegate.process(frame, pcm) : pcm;
    }
}
