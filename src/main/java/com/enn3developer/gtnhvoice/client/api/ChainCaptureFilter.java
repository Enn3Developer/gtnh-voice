package com.enn3developer.gtnhvoice.client.api;

import java.util.List;
import java.util.function.Supplier;

import com.enn3developer.gtnhvoice.api.client.ICapturePcmFilter;

final class ChainCaptureFilter implements ICapturePcmFilter {

    private final List<Supplier<FrameStage>> factories;
    private volatile PcmChainPipeline pipeline;

    ChainCaptureFilter(List<Supplier<FrameStage>> factories) {
        this.factories = factories;
        this.pipeline = new PcmChainPipeline(factories);
    }

    @Override
    public short[] process(short[] frame) {
        return pipeline.process(frame);
    }

    void reset() {
        pipeline = new PcmChainPipeline(factories);
    }
}
