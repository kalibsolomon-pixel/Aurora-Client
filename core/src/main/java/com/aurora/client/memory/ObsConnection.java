package com.aurora.client.memory;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/** Client-thread owner of one local connection. Vault access and backoff never block a frame. */
public final class ObsConnection {
    public interface Vault {
        String read(int port) throws Exception;
        void save(int port, String password) throws Exception;
        void forget(int port) throws Exception;
    }

    private static final int[] BACKOFF_SECONDS = {1, 2, 4, 8, 10};
    private final Vault vault;
    private final Executor main, worker;
    private final IntConsumer persist;
    private final BooleanSupplier autoBuffer;
    private final Consumer<String> notice;
    private final BiFunction<Integer, String, ObsClient> connect;
    private int generation, savedPort;
    private boolean waiting, updating;
    private ObsClient client;
    private String problem;

    public ObsConnection(Vault vault, Executor main, IntConsumer persist, BooleanSupplier autoBuffer) {
        this(vault, main, Thread::startVirtualThread, persist, autoBuffer, MemoryNotices::record,
                (port, password) -> ObsClient.connect(port, password, MemoryNotices::record));
    }

    ObsConnection(Vault vault, Executor main, Executor worker, IntConsumer persist, BooleanSupplier autoBuffer,
                  Consumer<String> notice, BiFunction<Integer, String, ObsClient> connect) {
        this.vault = vault;
        this.main = main;
        this.worker = worker;
        this.persist = persist;
        this.autoBuffer = autoBuffer;
        this.notice = notice;
        this.connect = connect;
    }

    public ObsClient client() { return client; }
    public int savedPort() { return savedPort; }
    public boolean updating() { return updating; }
    public ObsClient.Phase phase() {
        if (waiting) return ObsClient.Phase.CONNECTING;
        return client == null ? ObsClient.Phase.CLOSED : client.phase();
    }
    public String status() {
        if (problem != null) return problem;
        if (waiting) return "Waiting for OBS...";
        if (updating) return "Updating saved connection...";
        return client == null ? "Local connection only" : client.status();
    }

    public void startup(int port) {
        if (port < 1 || port > 65535) return;
        savedPort = port;
        reconnect();
    }

    public void reconnect() {
        if (savedPort == 0 || updating || phase() != ObsClient.Phase.CLOSED) return;
        int port = savedPort;
        int attempt = ++generation;
        problem = null;
        waiting = true;
        CompletableFuture.supplyAsync(() -> {
            try { return vault.read(port); }
            catch (Exception | LinkageError unavailable) { return null; }
        }, worker).thenAcceptAsync(password -> {
            if (attempt != generation) return;
            if (password == null || password.isEmpty()) {
                waiting = false;
                problem = "Cannot read saved password";
            } else retry(attempt, port, password, 0);
        }, main);
    }

    private void retry(int attempt, int port, String password, int index) {
        if (attempt != generation) return;
        client = connect.apply(port, password);
        client.handshake.thenAcceptAsync(result -> {
            if (attempt != generation) return;
            if (result == ObsClient.Handshake.FAILED && index < BACKOFF_SECONDS.length) {
                CompletableFuture.delayedExecutor(BACKOFF_SECONDS[index], TimeUnit.SECONDS, main)
                        .execute(() -> retry(attempt, port, password, index + 1));
                return;
            }
            waiting = false;
            if (result == ObsClient.Handshake.AUTHENTICATED) {
                if (autoBuffer.getAsBoolean()) client.startBufferIfIdle();
                watch(attempt, client);
            } else if (result == ObsClient.Handshake.NO_PASSWORD) {
                disconnect();
                problem = "Enable OBS authentication";
            } else if (result == ObsClient.Handshake.REJECTED) {
                problem = "Forget and update password";
                notice.accept("OBS rejected the saved password. Forget it and pair again in Memory.");
            }
        }, main);
    }

    public void paste(int port, String password, boolean remember) {
        if (phase() != ObsClient.Phase.CLOSED || updating) return;
        int attempt = ++generation;
        problem = null;
        client = connect.apply(port, password);
        String toSave = remember && savedPort == 0 && !password.isEmpty() ? password : null;
        client.handshake.thenAcceptAsync(result -> {
            if (attempt != generation) return;
            if ((result == ObsClient.Handshake.AUTHENTICATED || result == ObsClient.Handshake.NO_PASSWORD)
                    && autoBuffer.getAsBoolean()) client.startBufferIfIdle();
            if (toSave == null) return;
            if (result == ObsClient.Handshake.AUTHENTICATED) {
                update(port, toSave);
            } else if (result == ObsClient.Handshake.NO_PASSWORD) {
                notice.accept("OBS did not request a password. Nothing saved.");
            }
        }, main);
    }

    private void watch(int attempt, ObsClient session) {
        session.closed.thenRunAsync(() -> {
            if (attempt == generation) reconnect();
        }, main);
    }

    public void disconnect() {
        generation++;
        waiting = false;
        problem = null;
        if (client != null) client.disconnect();
        client = null;
    }

    public void forget() {
        if (updating || savedPort == 0) return;
        if (phase() == ObsClient.Phase.CONNECTING) disconnect();
        else generation++; // Keep live controls until the user disconnects.
        int port = savedPort;
        savedPort = 0;
        persist.accept(0); // A locked or missing vault must not keep auto-connect enabled.
        update(port, null);
    }

    private void update(int port, String password) {
        updating = true;
        problem = null;
        int attempt = generation;
        boolean forget = password == null;
        CompletableFuture.runAsync(() -> {
            try {
                if (forget) vault.forget(port);
                else vault.save(port, password);
            } catch (Exception | LinkageError unavailable) {
                throw new IllegalStateException("OS password store unavailable");
            }
        }, worker).whenCompleteAsync((ignored, error) -> {
            updating = false;
            if (error != null) {
                problem = forget ? "Check password store" : "Password not saved";
                notice.accept(forget ? "Auto-connect off. Check your password store to remove the OBS entry."
                        : "Could not save OBS password. Check your system password store.");
                return;
            }
            if (!forget) {
                savedPort = port;
                persist.accept(port);
                if (attempt == generation) watch(attempt, client);
            }
            notice.accept(forget ? "OBS password forgotten" : "OBS auto-connect enabled");
        }, main);
    }
}
