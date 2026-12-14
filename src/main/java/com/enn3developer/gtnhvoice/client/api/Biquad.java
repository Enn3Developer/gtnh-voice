package com.enn3developer.gtnhvoice.client.api;

import com.enn3developer.gtnhvoice.api.client.VoiceFormat;

/**
 * RBJ-cookbook 2nd-order Direct-Form-I IIR section (high-pass or low-pass). Implements {@link FrameStage}
 * directly so the 960-sample inner loop keeps delay-line state in registers with zero per-sample dispatch.
 */
final class Biquad implements FrameStage {

    static final double BUTTERWORTH_Q = 1.0 / Math.sqrt(2.0);

    private final double b0;
    private final double b1;
    private final double b2;
    private final double a1;
    private final double a2;

    private double x1;
    private double x2;
    private double y1;
    private double y2;

    private Biquad(double b0, double b1, double b2, double a1, double a2) {
        this.b0 = b0;
        this.b1 = b1;
        this.b2 = b2;
        this.a1 = a1;
        this.a2 = a2;
    }

    static Biquad highPass(double hz, double q) {
        double w0 = omega(hz);
        double cos = Math.cos(w0);
        double alpha = Math.sin(w0) / (2.0 * q);
        double b0 = (1.0 + cos) / 2.0;
        double b1 = -(1.0 + cos);
        double b2 = (1.0 + cos) / 2.0;
        return normalized(b0, b1, b2, 1.0 + alpha, -2.0 * cos, 1.0 - alpha);
    }

    static Biquad lowPass(double hz, double q) {
        double w0 = omega(hz);
        double cos = Math.cos(w0);
        double alpha = Math.sin(w0) / (2.0 * q);
        double b0 = (1.0 - cos) / 2.0;
        double b1 = 1.0 - cos;
        double b2 = (1.0 - cos) / 2.0;
        return normalized(b0, b1, b2, 1.0 + alpha, -2.0 * cos, 1.0 - alpha);
    }

    private static double omega(double hz) {
        return 2.0 * Math.PI * hz / VoiceFormat.SAMPLE_RATE;
    }

    private static Biquad normalized(double b0, double b1, double b2, double a0, double a1, double a2) {
        return new Biquad(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0);
    }

    @Override
    public void process(double[] frame) {
        double lb0 = b0;
        double lb1 = b1;
        double lb2 = b2;
        double la1 = a1;
        double la2 = a2;
        double lx1 = x1;
        double lx2 = x2;
        double ly1 = y1;
        double ly2 = y2;

        for (int i = 0; i < frame.length; i++) {
            double x = frame[i];
            double y = lb0 * x + lb1 * lx1 + lb2 * lx2 - la1 * ly1 - la2 * ly2;
            lx2 = lx1;
            lx1 = x;
            ly2 = ly1;
            ly1 = y;
            frame[i] = y;
        }

        x1 = lx1;
        x2 = lx2;
        y1 = ly1;
        y2 = ly2;
    }

    double step(double x) {
        double y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2;
        x2 = x1;
        x1 = x;
        y2 = y1;
        y1 = y;
        return y;
    }
}
