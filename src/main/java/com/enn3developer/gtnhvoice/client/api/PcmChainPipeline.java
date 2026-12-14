package com.enn3developer.gtnhvoice.client.api;

import java.util.List;
import java.util.function.Supplier;

import org.jetbrains.annotations.Nullable;

import com.enn3developer.gtnhvoice.api.client.IPlaybackFrame;
import com.enn3developer.gtnhvoice.api.client.VoiceFormat;

/** Stateful per-source / per-session execution instance of a compiled {@code IPcmChain}. */
final class PcmChainPipeline {

    private final FrameStage[] stages;
    private final double[] buffer = new double[VoiceFormat.FRAME_SAMPLES];

    PcmChainPipeline(List<Supplier<FrameStage>> factories) {
        stages = instantiate(factories);
    }

    static FrameStage[] instantiate(List<Supplier<FrameStage>> factories) {
        FrameStage[] stages = new FrameStage[factories.size()];
        for (int i = 0; i < stages.length; i++) {
            stages[i] = factories.get(i)
                .get();
        }
        return stages;
    }

    short[] process(short[] frame) {
        return process(null, frame);
    }

    short[] process(@Nullable IPlaybackFrame context, short[] frame) {
        for (int i = 0; i < frame.length; i++) {
            buffer[i] = PcmSamples.toNormalized(frame[i]);
        }
        for (FrameStage stage : stages) {
            stage.process(context, buffer);
        }
        for (int i = 0; i < frame.length; i++) {
            frame[i] = PcmSamples.toPcm(buffer[i]);
        }
        return frame;
    }
}
