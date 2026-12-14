package com.enn3developer.gtnhvoice.client.capture;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;

import com.enn3developer.gtnhvoice.GtnhVoice;

/** Owns the {@link CaptureThread} lifecycle and PCM frame hand-off queue. */
public class CaptureManager {

    private static final int QUEUE_CAPACITY = 50;

    private final BlockingQueue<short[]> frameQueue = new ArrayBlockingQueue<>(QUEUE_CAPACITY);

    private volatile String deviceName;
    private volatile boolean muted;
    private CaptureThread captureThread;

    public BlockingQueue<short[]> getFrameQueue() {
        return frameQueue;
    }

    public boolean isCapturing() {
        return captureThread != null && captureThread.isAlive();
    }

    public boolean isMuted() {
        return muted;
    }

    public synchronized void setMuted(boolean muted) {
        this.muted = muted;
        if (captureThread != null) {
            captureThread.setMuted(muted);
        }
        GtnhVoice.LOG.debug("[Capture] Mute set to {}", muted);
    }

    public synchronized void start() {
        if (isCapturing()) return;

        frameQueue.clear();
        captureThread = new CaptureThread(frameQueue, deviceName, muted);
        captureThread.start();
        GtnhVoice.LOG.debug("[Capture] Started (device={})", deviceName == null ? "<default>" : deviceName);
    }

    public synchronized void stop() {
        if (captureThread == null) return;

        captureThread.shutdown();
        try {
            captureThread.join(2000);
        } catch (InterruptedException e) {
            Thread.currentThread()
                .interrupt();
        }
        captureThread = null;
        muted = false;
        GtnhVoice.LOG.debug("[Capture] Stopped");
    }

    public synchronized void setInputDevice(String deviceName) {
        this.deviceName = deviceName;
        if (!isCapturing()) return;

        GtnhVoice.LOG.info("[Capture] Hotswapping input device to {}", deviceName == null ? "<default>" : deviceName);
        boolean wasMuted = muted;
        stop();
        muted = wasMuted;
        start();
    }
}
