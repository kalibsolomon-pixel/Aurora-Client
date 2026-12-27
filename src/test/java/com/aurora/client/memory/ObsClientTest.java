package com.aurora.client.memory;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;

class ObsClientTest {
    private final List<String> notices = new ArrayList<>();
    private final ObsClient obs = new ObsClient("fixture", notices::add);
    private final Socket socket = new Socket();

    private void receive(int op, String data) {
        obs.onText(socket, "{\"op\":" + op + ",\"d\":", false);
        obs.onText(socket, data + "}", true);
    }

    private void identify() {
        obs.onOpen(socket);
        receive(0, """
                {"authentication":{"salt":"salty","challenge":"challenge"}}
                """);
        var hello = socket.writes.getFirst();
        assertFalse(hello.toString().contains("fixture"));
        assertEquals("CQbw93gxVUo3fnkdFx7F/3I/G5th7hSW67ibzg25OMY=", hello.getAsJsonObject("d").get("authentication").getAsString());
        receive(2, "{\"negotiatedRpcVersion\":1}");
    }

    private void reply(String type, String fields) {
        var request = socket.writes.stream().map(w -> w.getAsJsonObject("d"))
                .filter(d -> d.has("requestType") && d.get("requestType").getAsString().equals(type))
                .reduce((first, last) -> last).orElseThrow();
        receive(7, """
                {"requestType":"%s","requestId":%s,"requestStatus":{"result":%b},"responseData":%s}
                """.formatted(type, request.get("requestId"), fields != null, fields));
    }

    @Test void handshakeWaitsForBothStatusesAndNeverStartsCapture() {
        identify();
        reply("GetRecordStatus", """
                {"outputActive":true,"outputPaused":true,"outputDuration":4270}
                """);
        assertEquals(ObsClient.Phase.CONNECTING, obs.phase());
        assertFalse(obs.handshake.isDone());
        reply("GetReplayBufferStatus", null);
        assertEquals(ObsClient.Phase.READY, obs.phase());
        assertEquals(ObsClient.Handshake.AUTHENTICATED, obs.handshake.getNow(null));
        assertEquals(4270, obs.recording().elapsedMs());
        assertTrue(obs.recording().paused());
        int before = socket.writes.size();
        obs.save();
        assertEquals(before, socket.writes.size());
        assertTrue(socket.writes.stream().skip(1).allMatch(w -> w.getAsJsonObject("d").get("requestType").getAsString().startsWith("Get")));
        receive(5, """
                {"eventType":"ReplayBufferStateChanged","eventData":{"outputActive":true}}
                """);
        obs.save();
        assertTrue(socket.writes.getLast().toString().contains("SaveReplayBuffer"));
        receive(5, """
                {"eventType":"ReplayBufferSaved","eventData":{"savedReplayPath":"/private/recordings/clip.mkv"}}
                """);
        assertEquals("Video clip saved in OBS", notices.getLast());
    }

    private void bufferStatus(String status) {
        identify();
        reply("GetReplayBufferStatus", status);
        reply("GetRecordStatus", """
                {"outputActive":false,"outputPaused":false,"outputDuration":0}
                """);
        assertEquals(ObsClient.Phase.READY, obs.phase());
    }

    @Test void autoStartOnlyRequestsTheIdleBufferOnceAndRespectsStop() {
        bufferStatus("{\"outputActive\":false}");
        int before = socket.writes.size();
        obs.startBufferIfIdle();
        obs.startBufferIfIdle();
        assertEquals(before + 1, socket.writes.size());
        assertEquals("StartReplayBuffer", socket.writes.getLast().getAsJsonObject("d").get("requestType").getAsString());
        assertFalse(obs.buffering());
        receive(5, """
                {"eventType":"ReplayBufferStateChanged","eventData":{"outputActive":true}}
                """);
        assertTrue(obs.buffering());
        obs.buffer(false);
        receive(5, """
                {"eventType":"ReplayBufferStateChanged","eventData":{"outputActive":false}}
                """);
        obs.startBufferIfIdle();
        assertFalse(obs.buffering());
        assertEquals(before + 2, socket.writes.size());
    }

    @Test void activeBufferIsLeftAlone() {
        bufferStatus("{\"outputActive\":true}");
        int before = socket.writes.size();
        obs.startBufferIfIdle();
        assertEquals(before, socket.writes.size());
        assertTrue(notices.isEmpty());
    }

    @Test void unavailableBufferGivesSetupHintWithoutStartingAnything() {
        bufferStatus(null);
        int before = socket.writes.size();
        obs.startBufferIfIdle();
        assertEquals(before, socket.writes.size());
        assertTrue(notices.getLast().contains("OBS Settings"));
    }

    @Test void bufferEventSupersedesInitialStatusBeforeAutoStart() {
        bufferStatus("{\"outputActive\":false}");
        int before = socket.writes.size();
        receive(5, """
                {"eventType":"ReplayBufferStateChanged","eventData":{"outputActive":false}}
                """);
        obs.startBufferIfIdle();
        assertEquals(before, socket.writes.size());
    }

    @Test void lateStatusCannotResurrectStoppedRecording() {
        identify();
        reply("GetReplayBufferStatus", "{\"outputActive\":false}");
        receive(5, """
                {"eventType":"RecordStateChanged","eventData":{"outputState":"OBS_WEBSOCKET_OUTPUT_STARTED"}}
                """);
        assertTrue(obs.recording().active());
        receive(5, """
                {"eventType":"RecordStateChanged","eventData":{"outputState":"OBS_WEBSOCKET_OUTPUT_STOPPED"}}
                """);
        reply("GetRecordStatus", """
                {"outputActive":true,"outputPaused":false,"outputDuration":2345}
                """);
        assertFalse(obs.recording().active());
        assertEquals(ObsClient.Phase.READY, obs.phase());
    }

    @Test void sceneAndMicrophoneUseOnlyAdvertisedSources() {
        identify();
        reply("GetRecordStatus", """
                {"outputActive":false,"outputPaused":false,"outputDuration":0}
                """);
        reply("GetReplayBufferStatus", "{\"outputActive\":false}");
        reply("GetSceneList", """
                {"currentProgramSceneName":"A","scenes":[{"sceneName":"A"},{"sceneName":"B"}]}
                """);
        int before = socket.writes.size();
        obs.select("Unknown");
        obs.mute();
        assertEquals(before, socket.writes.size());
        obs.select("B");
        assertTrue(socket.writes.getLast().toString().contains("SetCurrentProgramScene"));
        reply("GetSpecialInputs", "{\"mic1\":\"Desk\"}");
        reply("GetInputMute", "{\"inputMuted\":false}");
        obs.mute();
        var data = socket.writes.getLast().getAsJsonObject("d").getAsJsonObject("requestData");
        assertEquals("Desk", data.get("inputName").getAsString());
        assertTrue(data.get("inputMuted").getAsBoolean());
        receive(5, """
                {"eventType":"InputMuteStateChanged","eventData":{"inputName":"Desk","inputMuted":true}}
                """);
        assertEquals(Boolean.TRUE, obs.muted());
    }

    @Test void openServerCannotValidateAClipboardPassword() {
        obs.onOpen(socket);
        receive(0, "{}");
        receive(2, "{}");
        reply("GetRecordStatus", """
                {"outputActive":false,"outputPaused":false,"outputDuration":0}
                """);
        reply("GetReplayBufferStatus", null);
        assertEquals(ObsClient.Handshake.NO_PASSWORD, obs.handshake.getNow(null));
    }

    @Test void authenticationFailureDoesNotExposeServerTextOrSendCommands() {
        obs.onOpen(socket);
        receive(0, "{}");
        assertFalse(socket.writes.getFirst().toString().contains("authentication"));
        obs.onClose(socket, 4009, "sensitive server message");
        obs.record(true);
        assertEquals(1, socket.writes.size());
        assertEquals(ObsClient.Phase.CLOSED, obs.phase());
        assertEquals(ObsClient.Handshake.REJECTED, obs.handshake.getNow(null));
        assertFalse(obs.status().contains("sensitive"));
        assertThrows(IllegalArgumentException.class, () -> ObsClient.connect(65536, "", notices::add));
    }

    private static class Socket implements WebSocket {
        final List<JsonObject> writes = new ArrayList<>();
        public CompletableFuture<WebSocket> sendText(CharSequence data, boolean last) {
            writes.add(JsonParser.parseString(data.toString()).getAsJsonObject());
            return CompletableFuture.completedFuture(this);
        }
        public CompletableFuture<WebSocket> sendClose(int code, String reason) { return CompletableFuture.completedFuture(this); }
        public CompletableFuture<WebSocket> sendBinary(ByteBuffer data, boolean last) { throw new AssertionError(); }
        public CompletableFuture<WebSocket> sendPing(ByteBuffer data) { throw new AssertionError(); }
        public CompletableFuture<WebSocket> sendPong(ByteBuffer data) { throw new AssertionError(); }
        public void request(long n) {}
        public String getSubprotocol() { return ""; }
        public boolean isOutputClosed() { return false; }
        public boolean isInputClosed() { return false; }
        public void abort() {}
    }
}
