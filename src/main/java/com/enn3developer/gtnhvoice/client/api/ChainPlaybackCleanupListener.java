package com.enn3developer.gtnhvoice.client.api;

import java.util.List;
import java.util.UUID;

import com.enn3developer.gtnhvoice.api.client.IAudioLifecycleListener;

/** Isolated mod-owned listener that evicts per-source {@link ChainPlaybackFilter} pipelines on lifecycle events. */
final class ChainPlaybackCleanupListener implements IAudioLifecycleListener {

    private final List<ChainPlaybackFilter> chainFilters;

    ChainPlaybackCleanupListener(List<ChainPlaybackFilter> chainFilters) {
        this.chainFilters = chainFilters;
    }

    @Override
    public void sourceCreated(UUID sourceId, int sourceHandle) {
        for (ChainPlaybackFilter filter : chainFilters) {
            filter.evict(sourceId);
        }
    }

    @Override
    public void sourceDestroying(UUID sourceId, int sourceHandle) {
        for (ChainPlaybackFilter filter : chainFilters) {
            filter.evict(sourceId);
        }
    }

    @Override
    public void contextDestroying() {
        for (ChainPlaybackFilter filter : chainFilters) {
            filter.clear();
        }
    }
}
