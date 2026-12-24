package com.aurora.client.memory;

/** Keep requested capture separate from what the recorder can confirm. */
final class MemoryCaptureStatus {
    private MemoryCaptureStatus() {}

    static String recent(boolean enabled, boolean waiting, MemoryBuffer.Preview preview) {
        if (!enabled) return "Off";
        if (waiting) return "Starts next join";
        if (!preview.ready() || preview.durationMs() <= 0) return "Preparing the first frame…";
        long seconds = preview.durationMs() / 1000;
        return (seconds == 0 ? "<1 s" : seconds < 60 ? seconds + " s" : MemoryNotices.elapsed(preview.durationMs()))
                + " available";
    }

    static String voice(boolean mic, boolean open, boolean problem, boolean chat, boolean mod) {
        String input = open ? "open" : !mic ? "off" : problem ? "unavailable" : "enabled, closed";
        String voices = !chat ? "off" : mod ? "enabled" : "needs Simple Voice Chat";
        return "Mic " + input + " · Voice chat " + voices;
    }
}
