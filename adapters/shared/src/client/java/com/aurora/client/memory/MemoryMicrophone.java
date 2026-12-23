package com.aurora.client.memory;

import com.aurora.client.AuroraClient;
import com.aurora.client.config.AuroraConfig;
import org.lwjgl.openal.AL10;
import org.lwjgl.openal.ALC;
import org.lwjgl.openal.ALC10;
import org.lwjgl.openal.ALC11;
import org.lwjgl.openal.ALUtil;
import org.lwjgl.openal.EXTDisconnect;

import java.util.List;

/**
 * Records the player's microphone into Memory's buffer (ADR 0012), only while
 * the player has turned it on and a session is being recorded. The device is
 * open just for that time, so the system's own microphone indicator tells the
 * truth, and what it hears stays in the clips on this computer. Quiet frames
 * are dropped.
 */
public final class MemoryMicrophone {
    /** Try a missing or unplugged device again after this. */
    private static final long RETRY_MS = 5_000;

    private static Worker worker;
    private static long retryAt;
    /** The last frame's loudness in dBFS, for the settings' level meter. */
    private static volatile double level = -96;
    private static volatile boolean heard;
    private static volatile String problem;

    private static MemoryVoice.Encoder encoder = new MemoryVoice.Encoder(MemoryVoice.Source.MICROPHONE, null);
    private static MemoryVoice.Gate gate = new MemoryVoice.Gate();

    private MemoryMicrophone() {}

    /** Whether the microphone is open now. */
    public static boolean open() { return worker != null && worker.live; }

    /** Whether the last frame was loud enough to be recorded. */
    public static boolean heard() { return open() && heard; }

    public static double level() { return open() ? level : -96; }

    /** Why the microphone isn't recording although it should, or null. */
    public static String problem() { return worker == null ? problem : null; }

    /** The capture devices by name; empty when the system lists none. */
    public static List<String> devices() {
        try {
            List<String> names = ALUtil.getStringList(0L, ALC11.ALC_CAPTURE_DEVICE_SPECIFIER);
            return names == null ? List.of() : List.copyOf(names);
        } catch (Throwable t) {
            AuroraClient.LOGGER.debug("Memory could not list microphones", t);
            return List.of();
        }
    }

    /** Each client tick: opens and closes the device to match the setting and the session. */
    public static void tick(boolean wanted) {
        String device = AuroraConfig.get().memoryMicrophoneDevice;
        if (worker != null && (!worker.live || !wanted || !worker.device.equals(device))) {
            if (!worker.live) retryAt = System.currentTimeMillis() + RETRY_MS;
            stop();
        }
        if (!wanted) {
            problem = null;
            retryAt = 0;
        } else if (worker == null && System.currentTimeMillis() >= retryAt) {
            problem = null;
            worker = new Worker(device);
            worker.start();
        }
    }

    public static void stop() {
        if (worker != null) worker.live = false;
        worker = null;
        level = -96;
        heard = false;
    }

    /** One frame of 48 kHz mono speech, from the device or the acceptance probe. */
    public static synchronized void accept(short[] pcm, int count) {
        double loudness = MemoryVoice.decibels(pcm, 0, count);
        level = loudness;
        heard = gate.pass(loudness, AuroraConfig.get().memoryMicrophoneThreshold);
        if (heard && MemoryRecorder.playing()) MemoryRecorder.voice(encoder.encode(pcm, 0, count, 1, 0));
    }

    private static final class Worker extends Thread {
        final String device;
        volatile boolean live = true;

        Worker(String device) {
            super("Aurora-Memory-Microphone");
            this.device = device;
            setDaemon(true);
        }

        @Override public void run() {
            long handle = 0;
            try {
                // LWJGL loads the capture functions with the first capabilities; the game may have no sound device.
                ALC.createCapabilities(0L);
                handle = ALC11.alcCaptureOpenDevice(device.isEmpty() ? null : device, MemoryVoice.SAMPLE_RATE,
                        AL10.AL_FORMAT_MONO16, MemoryVoice.SAMPLE_RATE / 2);
                if (handle == 0) {
                    problem = device.isEmpty() ? "No microphone found" : "That microphone isn't connected";
                    return;
                }
                ALC11.alcCaptureStart(handle);
                boolean reportsLoss = ALC10.alcIsExtensionPresent(handle, "ALC_EXT_disconnect");
                short[] frame = new short[MemoryVoice.FRAME];
                while (live) {
                    int ready = ALC10.alcGetInteger(handle, ALC11.ALC_CAPTURE_SAMPLES);
                    if (ready >= frame.length) {
                        ALC11.alcCaptureSamples(handle, frame, frame.length);
                        accept(frame, frame.length);
                    } else if (reportsLoss && ALC10.alcGetInteger(handle, EXTDisconnect.ALC_CONNECTED) == 0) {
                        problem = "The microphone was unplugged";
                        return;
                    } else {
                        sleep(5);
                    }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Throwable t) {
                problem = "Couldn't use the microphone";
                AuroraClient.LOGGER.warn("Memory could not record the microphone", t);
            } finally {
                live = false;
                if (handle != 0) {
                    ALC11.alcCaptureStop(handle);
                    ALC11.alcCaptureCloseDevice(handle);
                }
            }
        }
    }
}
