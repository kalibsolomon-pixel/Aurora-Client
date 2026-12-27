package com.aurora.client.memory;

import com.aurora.client.adapter.NativeUi;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.feature.impl.MemoryFeature;
import com.aurora.client.util.AuroraKeybinds;
import net.minecraft.client.Minecraft;

/** Local control. The key target always starts on Replay. */
public final class MemoryObs {
    enum Target {
        REPLAY("Replay"), VIDEO("OBS video"), BOTH("Both");
        final String label;
        Target(String label) { this.label = label; }
    }

    static Target target = Target.REPLAY;
    static final ObsConnection connection = new ObsConnection(new ObsCredentials(),
            task -> Minecraft.getInstance().execute(task), port -> {
                AuroraConfig.get().memoryObsAutoPort = port;
                AuroraConfig.save();
            }, () -> AuroraConfig.get().memoryObsStartReplayBuffer);
    static String port = "4455";

    private MemoryObs() {}

    public static void open() {
        var mc = Minecraft.getInstance();
        NativeUi.setScreen(mc, new MemoryObsScreen(NativeUi.screen(mc)));
    }

    public static void startup() {
        var cfg = AuroraConfig.get();
        if (cfg.memoryObsAutoPort > 0 && cfg.memoryObsAutoPort <= 65535) {
            port = Integer.toString(cfg.memoryObsAutoPort);
            connection.startup(cfg.memoryObsAutoPort);
        }
        if (cfg.memoryStartObs) launch();
    }

    public static void launch() {
        connection.reconnect();
        Thread.startVirtualThread(() -> MemoryNotices.record(ObsLauncher.launch()));
    }

    static boolean online() { return connection.phase() == ObsClient.Phase.READY; }

    public static void disconnect() {
        connection.disconnect();
        target = Target.REPLAY;
    }

    public static void keys(Minecraft mc, boolean replayEnabled) {
        // Drain disabled bindings too, so a stale press cannot start OBS when a player opts in.
        boolean clip = AuroraKeybinds.consumePress("key.aurora.memory_clip");
        boolean record = AuroraKeybinds.consumePress("key.aurora.memory_record");
        boolean pause = AuroraKeybinds.consumePress("key.aurora.memory_pause");
        if ((!clip && !record && !pause) || (!replayEnabled && target == Target.REPLAY)) return;
        dispatch(mc, replayEnabled, clip, record, pause);
    }

    private static void dispatch(Minecraft mc, boolean replayEnabled, boolean clip, boolean record, boolean pause) {
        var client = connection.client();
        boolean replay = target != Target.VIDEO && replayEnabled;
        boolean video = target != Target.REPLAY && online();
        if (!video && target != Target.REPLAY) MemoryNotices.record("OBS offline. Reconnect in Memory.");
        if (!replay && target == Target.BOTH) MemoryNotices.record("Replay capture is off");
        if (clip) {
            if (video) client.save();
            if (replay) MemoryFeature.saveClip(mc);
        }

        // In Both mode a partial start must never turn Stop into Start on the idle recorder.
        boolean replayOn = replay && (MemoryRecording.active() || MemoryRecording.checking());
        boolean videoOn = video && client.recording().active();
        if (record) {
            boolean start = !replayOn && !videoOn;
            if (video && (start || videoOn)) client.record(start);
            if (replay && (start || replayOn)) MemoryRecording.toggle(mc);
        } else if (pause) {
            boolean resume = (replayOn && MemoryRecording.paused()) || (videoOn && client.recording().paused());
            if (videoOn && client.recording().paused() == resume) client.pause(!resume);
            if (replayOn && MemoryRecording.paused() == resume) MemoryRecording.togglePause();
            if (!replayOn && !videoOn && (replay || video)) MemoryNotices.record("Not recording");
        }
    }
}
