package com.aurora.client.memory;

import com.aurora.client.config.ConfigDirectory;
import com.sun.jna.Library;
import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.Structure;
import com.sun.jna.WString;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.PointerByReference;
import com.sun.jna.win32.StdCallLibrary;

import java.io.IOException;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static java.nio.charset.StandardCharsets.UTF_8;

/** One generic credential per game directory and OBS port. Only invoked on a worker. */
final class ObsCredentials implements ObsConnection.Vault {
    private enum Action { READ, SAVE, FORGET }
    private static final int LIMIT = 4096;

    @Override public String read(int port) throws IOException {
        byte[] bytes = access(port, Action.READ, null);
        try { return new String(bytes, UTF_8); }
        finally { Arrays.fill(bytes, (byte) 0); }
    }

    @Override public void save(int port, String password) throws IOException {
        byte[] bytes = password.getBytes(UTF_8);
        try { access(port, Action.SAVE, bytes); }
        finally { Arrays.fill(bytes, (byte) 0); }
    }

    @Override public void forget(int port) throws IOException {
        access(port, Action.FORGET, null);
    }

    private static byte[] access(int port, Action action, byte[] password) throws IOException {
        String dir = ConfigDirectory.get().toAbsolutePath().normalize().toString();
        String key = "Aurora/OBS/" + UUID.nameUUIDFromBytes(dir.getBytes(UTF_8)) + "/" + port;
        return switch (MemoryFfmpegPlan.detectOs(System.getProperty("os.name", ""))) {
            case WINDOWS -> windows(key, action, password);
            case MACOS -> keychain(key, action, password);
            case LINUX -> secretTool(key, action, password);
            default -> throw new IOException();
        };
    }

    private static byte[] copy(Pointer data, int size) throws IOException {
        if (data == null || size <= 0 || size > LIMIT) throw new IOException();
        return data.getByteArray(0, size);
    }

    private interface WinCred extends StdCallLibrary {
        WinCred API = Native.load("Advapi32", WinCred.class);
        int GENERIC = 1, LOCAL_MACHINE = 2, NOT_FOUND = 1168;
        boolean CredWriteW(Credential credential, int flags);
        boolean CredReadW(WString key, int type, int flags, PointerByReference result);
        boolean CredDeleteW(WString key, int type, int flags);
        void CredFree(Pointer result);
    }

    @Structure.FieldOrder({"flags", "type", "target", "comment", "timeLow", "timeHigh", "size", "blob",
            "persist", "count", "attributes", "alias", "user"})
    public static final class Credential extends Structure {
        public int flags, type;
        public WString target, comment;
        public int timeLow, timeHigh, size;
        public Pointer blob;
        public int persist, count;
        public Pointer attributes;
        public WString alias, user;

        public Credential() {}
        Credential(Pointer address) { super(address); read(); }
    }

    private static byte[] windows(String key, Action action, byte[] password) throws IOException {
        var api = WinCred.API;
        var target = new WString(key);
        if (action == Action.FORGET) {
            if (!api.CredDeleteW(target, WinCred.GENERIC, 0) && Native.getLastError() != WinCred.NOT_FOUND)
                throw new IOException();
        } else if (action == Action.SAVE) {
            try (var data = new Memory(password.length)) {
                data.write(0, password, 0, password.length);
                var item = new Credential();
                item.type = WinCred.GENERIC;
                item.target = target;
                item.user = new WString("OBS Studio");
                item.size = password.length;
                item.blob = data;
                item.persist = WinCred.LOCAL_MACHINE;
                try { if (!api.CredWriteW(item, 0)) throw new IOException(); }
                finally { data.clear(); }
            }
        } else {
            var ref = new PointerByReference();
            if (!api.CredReadW(target, WinCred.GENERIC, 0, ref)) throw new IOException();
            try {
                var item = new Credential(ref.getValue());
                return copy(item.blob, item.size);
            } finally { api.CredFree(ref.getValue()); }
        }
        return null;
    }

    private interface Keychain extends Library {
        Keychain API = Native.load("Security", Keychain.class);
        int NOT_FOUND = -25300;
        int SecKeychainFindGenericPassword(Pointer chain, int length, byte[] service, int size, byte[] account,
                                           IntByReference count, PointerByReference data, PointerByReference item);
        int SecKeychainAddGenericPassword(Pointer chain, int length, byte[] service, int size, byte[] account,
                                          int count, byte[] data, PointerByReference item);
        int SecKeychainItemModifyAttributesAndData(Pointer item, Pointer attributes, int count, byte[] data);
        int SecKeychainItemDelete(Pointer item);
        int SecKeychainItemFreeContent(Pointer attributes, Pointer data);
    }

    private interface CoreFoundation extends Library {
        CoreFoundation API = Native.load("CoreFoundation", CoreFoundation.class);
        void CFRelease(Pointer item);
    }

    private static byte[] keychain(String key, Action action, byte[] password) throws IOException {
        var api = Keychain.API;
        byte[] service = "Aurora Client".getBytes(UTF_8), account = key.getBytes(UTF_8);
        var count = new IntByReference();
        var data = new PointerByReference();
        var item = new PointerByReference();
        boolean read = action == Action.READ;
        int result = api.SecKeychainFindGenericPassword(null, service.length, service, account.length, account,
                read ? count : null, read ? data : null, item);
        try {
            if (result == Keychain.NOT_FOUND && !read) {
                if (action == Action.FORGET) return null;
                result = api.SecKeychainAddGenericPassword(null, service.length, service, account.length, account,
                        password.length, password, null);
            } else if (result == 0) {
                if (read) return copy(data.getValue(), count.getValue());
                result = action == Action.FORGET ? api.SecKeychainItemDelete(item.getValue())
                        : api.SecKeychainItemModifyAttributesAndData(item.getValue(), null, password.length, password);
            }
            if (result != 0) throw new IOException();
            return null;
        } finally {
            if (data.getValue() != null) api.SecKeychainItemFreeContent(null, data.getValue());
            if (item.getValue() != null) CoreFoundation.API.CFRelease(item.getValue());
        }
    }

    private static byte[] secretTool(String key, Action action, byte[] password) throws IOException {
        String tool = "/usr/bin/secret-tool";
        ProcessBuilder command = switch (action) {
            case READ -> new ProcessBuilder(tool, "lookup", "aurora-obs", key);
            case SAVE -> new ProcessBuilder(tool, "store", "--label=Aurora Client OBS", "aurora-obs", key);
            case FORGET -> new ProcessBuilder(tool, "clear", "aurora-obs", key);
        };
        Process process = command.redirectError(ProcessBuilder.Redirect.DISCARD).start();
        try (var output = process.getInputStream()) {
            try (var input = process.getOutputStream()) {
                if (password != null) input.write(password);
            }
            if (!process.waitFor(15, TimeUnit.SECONDS) || process.exitValue() != 0) throw new IOException();
            if (action != Action.READ) return null;
            byte[] result = output.readNBytes(LIMIT + 1);
            if (result.length > LIMIT) throw new IOException();
            return result;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException();
        } finally { process.destroyForcibly(); }
    }
}
