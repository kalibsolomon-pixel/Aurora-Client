package com.aurora.client.memory;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.stream.StreamSupport;

/**
 * One local obs-websocket 5 session. No capture or encoding in Minecraft.
 * The listener owns protocol state. The HUD reads a volatile snapshot without polling OBS.
 */
public final class ObsClient implements WebSocket.Listener {
    enum Handshake { AUTHENTICATED, NO_PASSWORD, REJECTED, FAILED }
    final CompletableFuture<Handshake> handshake = new CompletableFuture<>();
    final CompletableFuture<Void> closed = new CompletableFuture<>();
    public enum Phase { CONNECTING, READY, CLOSED }
    public record Recording(boolean active, boolean paused, long duration, long since) {
        public long elapsedMs() {
            return duration + (active && !paused ? (System.nanoTime() - since) / 1_000_000 : 0);
        }
    }

    private static final int CONFIG = 2, SCENES = 4, INPUTS = 8, OUTPUTS = 64;
    private static final int MAX_MESSAGE = 1 << 20;
    private static final String OFFLINE = "OBS disconnected. Check OBS for active recordings.";
    private final Consumer<String> notice;
    private final StringBuilder message = new StringBuilder();
    private final Map<String, String> pending = new HashMap<>();
    private CompletableFuture<?> writes = CompletableFuture.completedFuture(null);
    private WebSocket socket;
    private int sequence;
    private String password;
    private boolean challenged, identified, haveRecording;
    private enum InitialBuffer { WAITING, IDLE, UNAVAILABLE, SETTLED }
    private InitialBuffer initialBuffer = InitialBuffer.WAITING;
    private volatile Phase phase = Phase.CONNECTING;
    private volatile String status = "Connecting to OBS...";
    private volatile Recording recording = new Recording(false, false, 0, 0);
    private volatile boolean buffering, stopping;
    private volatile String directory = "", scene = "", mic = "";
    private volatile Boolean muted;
    private volatile List<String> scenes = List.of();

    ObsClient(String password, Consumer<String> notice) {
        this.password = password;
        this.notice = notice;
    }

    private static class Transport {
        static final HttpClient HTTP = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY)
                .connectTimeout(Duration.ofSeconds(4)).build();
    }

    public static ObsClient connect(int port, String password, Consumer<String> notice) {
        if (port < 1 || port > 65535) throw new IllegalArgumentException("Invalid OBS port");
        var client = new ObsClient(password, notice);
        CompletableFuture.runAsync(() -> Transport.HTTP.newWebSocketBuilder()
                .connectTimeout(Duration.ofSeconds(4))
                .buildAsync(URI.create("ws://127.0.0.1:" + port), client)
                .exceptionally(error -> { client.fail(); return null; }))
                .exceptionally(error -> { client.fail(); return null; });
        CompletableFuture.delayedExecutor(8, TimeUnit.SECONDS).execute(client::checkHandshake);
        return client;
    }

    public Phase phase() { return phase; }
    public String status() { return status; }
    public Recording recording() { return recording; }
    public boolean stopping() { return stopping; }
    public boolean buffering() { return buffering; }
    public String directory() { return directory; }
    public List<String> scenes() { return scenes; }
    public String scene() { return scene; }
    public Boolean muted() { return muted; }

    public synchronized void record(boolean start) {
        if (stopping) notice.accept("OBS is finishing the recording");
        else command(start ? "StartRecord" : "StopRecord", null);
    }
    public synchronized void pause(boolean pause) { command(pause ? "PauseRecord" : "ResumeRecord", null); }
    // A manual command or an OBS event can beat the client-thread handshake callback.
    synchronized void startBufferIfIdle() {
        if (phase != Phase.READY) return;
        if (initialBuffer == InitialBuffer.IDLE) buffer(true);
        else if (initialBuffer == InitialBuffer.UNAVAILABLE)
            notice.accept("Check Replay Buffer in OBS Settings > Output");
    }

    public synchronized void buffer(boolean start) {
        if (phase == Phase.READY) initialBuffer = InitialBuffer.SETTLED;
        command(start ? "StartReplayBuffer" : "StopReplayBuffer", null);
    }
    public synchronized void save() {
        if (phase == Phase.READY && !buffering) notice.accept("Start the OBS Replay Buffer before saving video");
        else command("SaveReplayBuffer", null);
    }
    public synchronized void select(String name) {
        if (scenes.contains(name)) command("SetCurrentProgramScene", field("sceneName", name));
    }
    public synchronized void mute() {
        if (muted == null) return;
        var data = field("inputName", mic);
        data.addProperty("inputMuted", !muted);
        command("SetInputMute", data);
    }

    private void command(String type, JsonObject data) {
        if (phase != Phase.READY) notice.accept("Connect to OBS in Memory first");
        else request(type, data);
    }

    public synchronized void disconnect() {
        if (socket != null && phase == Phase.READY) {
            WebSocket closing = socket;
            socket = null;
            writes.thenCompose(ignored -> closing.sendClose(WebSocket.NORMAL_CLOSURE, ""))
                    .orTimeout(2, TimeUnit.SECONDS).exceptionally(error -> { closing.abort(); return null; });
        }
        close("Disconnected");
    }

    private synchronized void checkHandshake() {
        if (phase == Phase.CONNECTING) fail();
    }

    private synchronized void fail() {
        close(phase == Phase.READY ? OFFLINE : "Check OBS, WebSocket settings and port");
    }

    private void close(String reason) {
        if (phase == Phase.CLOSED) return;
        boolean wasReady = phase == Phase.READY;
        status = reason;
        phase = Phase.CLOSED;
        password = null;
        pending.clear();
        handshake.complete(Handshake.FAILED);
        closed.complete(null);
        if (socket != null) socket.abort();
        if (wasReady && (recording.active() || buffering || !reason.equals("Disconnected"))) notice.accept(OFFLINE);
    }

    @Override public synchronized void onOpen(WebSocket ws) {
        if (phase == Phase.CLOSED) ws.abort();
        else {
            socket = ws;
            ws.request(1);
        }
    }

    @Override public synchronized CompletionStage<?> onClose(WebSocket ws, int code, String reason) {
        if (code == 4009) handshake.complete(Handshake.REJECTED);
        close(code == 4009 ? "OBS rejected the password" : OFFLINE);
        return null;
    }

    @Override public void onError(WebSocket ws, Throwable error) { fail(); }

    @Override public synchronized CompletionStage<?> onText(WebSocket ws, CharSequence text, boolean last) {
        if (phase == Phase.CLOSED) return null;
        if (message.length() + text.length() > MAX_MESSAGE) {
            close("OBS message too large");
            return null;
        }
        message.append(text);
        if (last) {
            try {
                var packet = JsonParser.parseString(message.toString()).getAsJsonObject();
                receive(packet.get("op").getAsInt(), packet.getAsJsonObject("d"));
            } catch (RuntimeException malformed) {
                close("Invalid OBS response");
            } finally {
                message.setLength(0);
            }
        }
        if (phase != Phase.CLOSED) ws.request(1);
        return null;
    }

    private void receive(int op, JsonObject data) {
        if (op == 0 && password != null) {
            var hello = new JsonObject();
            hello.addProperty("rpcVersion", 1);
            hello.addProperty("eventSubscriptions", OUTPUTS | SCENES | INPUTS | CONFIG);
            if (data.has("authentication")) {
                challenged = true;
                var auth = data.getAsJsonObject("authentication");
                String secret = digest(password + auth.get("salt").getAsString());
                hello.addProperty("authentication", digest(secret + auth.get("challenge").getAsString()));
            }
            password = null;
            write(1, hello);
        } else if (op == 2 && password == null && !identified) {
            identified = true;
            request("GetRecordStatus", null);
            request("GetReplayBufferStatus", null);
            refresh();
        } else if (op == 7 && identified) response(data);
        else if (op == 5 && identified) {
            String event = data.get("eventType").getAsString();
            var details = data.getAsJsonObject("eventData");
            switch (event) {
                case "RecordStateChanged" -> {
                    // A status request during teardown can still report active after the
                    // stopped event. Retire older replies and trust the final event.
                    pending.values().removeIf("GetRecordStatus"::equals);
                    String state = string(details, "outputState");
                    stopping = state.equals("OBS_WEBSOCKET_OUTPUT_STOPPING");
                    switch (state) {
                        case "OBS_WEBSOCKET_OUTPUT_STOPPING" -> {
                            recording = new Recording(true, true, recording.elapsedMs(), 0);
                            haveRecording = true;
                        }
                        case "OBS_WEBSOCKET_OUTPUT_STOPPED" -> {
                            recording = new Recording(false, false, 0, 0);
                            haveRecording = true;
                            notice.accept("OBS recording stopped");
                        }
                        case "OBS_WEBSOCKET_OUTPUT_STARTED" -> {
                            recording = new Recording(true, false, 0, System.nanoTime());
                            haveRecording = true;
                            notice.accept("OBS recording started");
                        }
                        default -> request("GetRecordStatus", null);
                    }
                    checkReady();
                }
                case "ReplayBufferStateChanged" -> {
                    pending.values().removeIf("GetReplayBufferStatus"::equals);
                    buffering = details.get("outputActive").getAsBoolean();
                    initialBuffer = InitialBuffer.SETTLED;
                    checkReady();
                }
                case "ReplayBufferSaved" -> notice.accept("Video clip saved in OBS");
                case "SceneListChanged", "CurrentProgramSceneChanged", "SceneNameChanged" -> request("GetSceneList", null);
                case "CurrentProfileChanged", "CurrentSceneCollectionChanged" -> refresh();
                case "InputNameChanged", "InputRemoved", "InputCreated" -> request("GetSpecialInputs", null);
                case "InputMuteStateChanged" -> {
                    if (!mic.isEmpty() && mic.equals(string(details, "inputName"))) {
                        pending.values().removeIf("GetInputMute"::equals);
                        muted = details.get("inputMuted").getAsBoolean();
                    }
                }
            }
        }
    }

    private void refresh() {
        request("GetSceneList", null);
        request("GetSpecialInputs", null);
        request("GetRecordDirectory", null);
    }

    private void response(JsonObject data) {
        String id = data.get("requestId").getAsString();
        String type = pending.remove(id);
        if (type == null || !type.equals(string(data, "requestType"))) return;
        if (!data.getAsJsonObject("requestStatus").get("result").getAsBoolean()) {
            if (type.equals("GetRecordStatus")) close("OBS recording status unavailable");
            else if (type.equals("GetReplayBufferStatus")) {
                buffering = false;
                initialBuffer = InitialBuffer.UNAVAILABLE;
                checkReady();
            } else if (!type.startsWith("Get")) notice.accept(switch (type) {
                case "StartReplayBuffer" -> "Enable Replay Buffer in OBS Settings > Output";
                case "SaveReplayBuffer" -> "OBS could not save the video clip";
                case "PauseRecord", "ResumeRecord" -> "OBS cannot pause or resume this recording";
                case "StartRecord", "StopRecord" -> "Recording command failed. Check OBS.";
                default -> "OBS control unavailable";
            });
            return;
        }
        var reply = data.getAsJsonObject("responseData");
        switch (type) {
            case "GetRecordStatus" -> {
                recording = new Recording(reply.get("outputActive").getAsBoolean(), reply.get("outputPaused").getAsBoolean(),
                        reply.get("outputDuration").getAsLong(), System.nanoTime());
                haveRecording = true;
            }
            case "GetReplayBufferStatus" -> {
                buffering = reply.get("outputActive").getAsBoolean();
                initialBuffer = buffering ? InitialBuffer.SETTLED : InitialBuffer.IDLE;
            }
            case "GetRecordDirectory" -> directory = string(reply, "recordDirectory");
            case "GetSceneList" -> {
                scene = string(reply, "currentProgramSceneName");
                scenes = StreamSupport.stream(reply.getAsJsonArray("scenes").spliterator(), false)
                        .map(item -> string(item.getAsJsonObject(), "sceneName")).toList();
            }
            case "GetSpecialInputs" -> {
                pending.values().removeIf("GetInputMute"::equals);
                muted = null;
                mic = string(reply, "mic1");
                if (!mic.isBlank()) request("GetInputMute", field("inputName", mic));
            }
            case "GetInputMute" -> muted = reply.get("inputMuted").getAsBoolean();
        }
        checkReady();
    }

    private void checkReady() {
        if (haveRecording && initialBuffer != InitialBuffer.WAITING && phase == Phase.CONNECTING) {
            status = "Connected";
            phase = Phase.READY;
            handshake.complete(challenged ? Handshake.AUTHENTICATED : Handshake.NO_PASSWORD);
        }
    }

    private void request(String type, JsonObject data) {
        if (pending.size() >= 64) { fail(); return; }
        String id = Integer.toString(++sequence);
        pending.put(id, type);
        var request = field("requestType", type);
        request.addProperty("requestId", id);
        if (data != null) request.add("requestData", data);
        write(6, request);
        CompletableFuture.delayedExecutor(8, TimeUnit.SECONDS).execute(() -> {
            synchronized (this) {
                if (pending.containsKey(id)) fail();
            }
        });
    }

    // The JDK rejects overlapping sendText calls, including the initial burst of status requests.
    private void write(int op, JsonObject data) {
        var packet = new JsonObject();
        packet.addProperty("op", op);
        packet.add("d", data);
        WebSocket destination = socket;
        writes = writes.thenCompose(ignored -> destination.sendText(packet.toString(), true))
                .exceptionally(error -> { fail(); return null; });
    }

    private static JsonObject field(String key, String value) {
        var data = new JsonObject();
        data.addProperty(key, value);
        return data;
    }

    private static String string(JsonObject data, String key) {
        return data == null || !data.has(key) || data.get(key).isJsonNull() ? "" : data.get(key).getAsString();
    }

    private static String digest(String input) {
        try {
            return Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256")
                    .digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }
}
