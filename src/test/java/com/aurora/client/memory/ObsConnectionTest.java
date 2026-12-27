package com.aurora.client.memory;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.profile.ProfileFieldSet;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;

import static org.junit.jupiter.api.Assertions.*;

class ObsConnectionTest {
    private final List<Integer> savedPorts = new ArrayList<>();
    private final List<String> notices = new ArrayList<>();
    private final List<ObsClient> sessions = new ArrayList<>();
    private final Vault vault = new Vault();
    private final ObsConnection connection = create(Runnable::run);

    private static class Vault implements ObsConnection.Vault {
        String value;
        int port, reads;
        boolean locked;
        public String read(int port) {
            reads++;
            return port == this.port ? value : null;
        }
        public void save(int port, String password) {
            if (locked) throw new IllegalStateException(password);
            this.port = port;
            value = password;
        }
        public void forget(int port) {
            if (locked) throw new IllegalStateException();
            assertEquals(this.port, port);
            value = null;
        }
    }

    private ObsConnection create(Executor worker) {
        return new ObsConnection(vault, Runnable::run, worker, savedPorts::add, () -> false, notices::add, (port, password) -> {
            assertEquals(18479, port);
            assertEquals("fixture", password);
            var session = new ObsClient(password, notices::add);
            sessions.add(session);
            return session;
        });
    }

    @Test void optInIsLocalAndInvalidPortsNeverOpenTheVault() {
        assertFalse(new AuroraConfig().memoryObsStartReplayBuffer);
        assertFalse(ProfileFieldSet.isProfileScoped("memoryObsStartReplayBuffer"));
        assertEquals(0, new AuroraConfig().memoryObsAutoPort);
        assertFalse(ProfileFieldSet.isProfileScoped("memoryObsAutoPort"));
        for (int port : List.of(-1, 0, 65536)) connection.startup(port);
        assertEquals(0, vault.reads);
        assertTrue(sessions.isEmpty());
    }

    @Test void remembersOnlyVerifiedPasswordsAndCanForgetAfterRestart() {
        connection.paste(18479, "fixture", true);
        assertNull(vault.value);
        connection.client().handshake.complete(ObsClient.Handshake.AUTHENTICATED);
        assertEquals("fixture", vault.value);
        assertEquals(List.of(18479), savedPorts);
        connection.disconnect();
        assertEquals(0, vault.reads);

        var next = create(Runnable::run);
        next.startup(savedPorts.getFirst());
        assertEquals(1, vault.reads);
        assertEquals(2, sessions.size());
        next.client().handshake.complete(ObsClient.Handshake.AUTHENTICATED);
        next.client().onError(null, new RuntimeException());
        assertEquals(3, sessions.size());
        next.forget();
        assertNull(vault.value);
        assertEquals(List.of(18479, 0), savedPorts);
        next.reconnect();
        assertEquals(3, sessions.size());
    }

    @Test void unauthenticatedRejectedAndOneTimeConnectionsNeverWriteClipboardContents() {
        for (var result : ObsClient.Handshake.values()) {
            connection.paste(18479, "fixture", result != ObsClient.Handshake.AUTHENTICATED);
            connection.client().handshake.complete(result);
            connection.disconnect();
            assertNull(vault.value);
        }
        assertTrue(savedPorts.isEmpty());
    }

    @Test void cancellationInvalidatesPendingReadsAndHandshakes() {
        vault.save(18479, "fixture");
        var work = new ArrayDeque<Runnable>();
        var pending = create(work::add);
        pending.startup(18479);
        pending.disconnect();
        work.remove().run();
        assertTrue(sessions.isEmpty());
        connection.paste(18479, "fixture", true);
        connection.disconnect();
        sessions.getFirst().handshake.complete(ObsClient.Handshake.AUTHENTICATED);
        assertTrue(savedPorts.isEmpty());
    }

    @Test void rejectedPasswordStopsAutomaticAttempts() {
        vault.save(18479, "fixture");
        connection.startup(18479);
        connection.client().onClose(null, 4009, "fixture");
        assertEquals(ObsClient.Phase.CLOSED, connection.phase());
        assertEquals(1, sessions.size());
        assertFalse(connection.status().contains("fixture"));
        assertFalse(notices.toString().contains("fixture"));
    }

    @Test void forgetDisablesStartupEvenIfTheVaultHasBeenLocked() {
        vault.save(18479, "fixture");
        connection.startup(18479);
        vault.locked = true;
        connection.forget();
        assertEquals(List.of(0), savedPorts);
        assertEquals(0, connection.savedPort());
        assertTrue(notices.getLast().contains("Check your password store"));
    }

    @Test void unavailableVaultDoesNotPersistOrEchoSecrets() {
        vault.locked = true;
        connection.paste(18479, "fixture", true);
        connection.client().handshake.complete(ObsClient.Handshake.AUTHENTICATED);
        assertEquals(0, connection.savedPort());
        assertTrue(savedPorts.isEmpty());
        assertFalse(notices.toString().contains("fixture"));
        assertFalse(connection.status().contains("fixture"));
        assertFalse(connection.updating());
    }
}
