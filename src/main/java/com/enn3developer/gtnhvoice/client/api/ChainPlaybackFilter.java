package com.enn3developer.gtnhvoice.client.api;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

import com.enn3developer.gtnhvoice.api.client.IPlaybackFrame;
import com.enn3developer.gtnhvoice.api.client.IPlaybackFrameFilter;

final class ChainPlaybackFilter implements IPlaybackFrameFilter {

    private final List<Supplier<FrameStage>> factories;
    private final Map<UUID, PcmChainPipeline> pipelines = new ConcurrentHashMap<>();

    ChainPlaybackFilter(List<Supplier<FrameStage>> factories) {
        this.factories = factories;
    }

    @Override
    public short[] process(IPlaybackFrame frame, short[] pcm) {
        UUID sourceId = frame.sourceId();
        PcmChainPipeline pipeline = pipelines.get(sourceId);
        if (pipeline == null) pipeline = pipelines.computeIfAbsent(sourceId, id -> new PcmChainPipeline(factories));
        return pipeline.process(frame, pcm);
    }

    void evict(UUID sourceId) {
        pipelines.remove(sourceId);
    }

    void clear() {
        pipelines.clear();
    }
}
