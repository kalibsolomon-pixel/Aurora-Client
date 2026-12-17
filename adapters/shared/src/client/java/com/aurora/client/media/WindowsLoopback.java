package com.aurora.client.media;

import com.sun.jna.Function;
import com.sun.jna.Memory;
import com.sun.jna.WString;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.Guid;
import com.sun.jna.platform.win32.Ole32;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.PointerByReference;

/**
 * Shared-mode WASAPI loopback of the selected render endpoint. No input endpoint,
 * files or helper processes. COM objects and packet buffers stay on this thread.
 */
final class WindowsLoopback {
    private static final int CLSCTX_ALL = 23, LOOPBACK = 0x20000, SILENT = 2;

    private static int invoke(Pointer self, int slot, Object... params) {
        Pointer method = self.getPointer(0).getPointer((long) slot * Native.POINTER_SIZE);
        Object[] args = new Object[params.length + 1];
        args[0] = self;
        System.arraycopy(params, 0, args, 1, params.length);
        int result = Function.getFunction(method, Function.ALT_CONVENTION).invokeInt(args);
        if (result < 0) throw new IllegalStateException("WASAPI error " + Integer.toHexString(result));
        return result;
    }

    record Output(String id, String name) {}

    // IMMDevice::GetId and PKEY_Device_FriendlyName. Only enumerate active render endpoints.
    private static Output describe(Pointer device) {
        var id = new PointerByReference();
        invoke(device, 5, id);
        String key;
        try { key = id.getValue().getWideString(0); }
        finally { Ole32.INSTANCE.CoTaskMemFree(id.getValue()); }

        var store = new PointerByReference();
        try (var property = new Memory(20); var variant = new Memory(24)) {
            invoke(device, 4, 0, store);
            var guid = new Guid.GUID("{a45c254e-df1c-4efd-8020-67d146a850e0}");
            guid.write();
            property.write(0, guid.getPointer().getByteArray(0, 16), 0, 16);
            property.setInt(16, 14);
            variant.clear();
            invoke(store.getValue(), 5, property, variant);
            try {
                if (variant.getShort(0) == 31) return new Output(key, variant.getPointer(8).getWideString(0));
            } finally {
                Function.getFunction("ole32", "PropVariantClear", Function.ALT_CONVENTION).invokeInt(new Object[]{variant});
            }
        } catch (RuntimeException | UnsatisfiedLinkError ignored) {
            // A driver can omit the friendly name. Keep its endpoint selectable.
        } finally {
            if (store.getValue() != null) invoke(store.getValue(), 2);
        }
        return new Output(key, "Playback device");
    }

    private static List<Output> outputs(Pointer enumerator) {
        var collection = new PointerByReference();
        var result = new ArrayList<Output>();
        result.add(new Output("", "Windows default"));
        try {
            invoke(enumerator, 3, 0, 1, collection); // eRender, DEVICE_STATE_ACTIVE
            var count = new IntByReference();
            invoke(collection.getValue(), 3, count);
            for (int i = 0; i < count.getValue(); i++) {
                var item = new PointerByReference();
                try {
                    invoke(collection.getValue(), 4, i, item);
                    result.add(describe(item.getValue()));
                } finally {
                    if (item.getValue() != null) invoke(item.getValue(), 2);
                }
            }
        } catch (RuntimeException ignored) {
            // Hot-unplug during enumeration must not prevent default playback.
        } finally {
            if (collection.getValue() != null) invoke(collection.getValue(), 2);
        }
        return List.copyOf(result);
    }

    static void run(BooleanSupplier visible, String selected, Consumer<List<Output>> devices,
                    Consumer<AudioSpectrum> publish) throws InterruptedException {
        Ole32 ole = Ole32.INSTANCE;
        if (ole.CoInitializeEx(null, Ole32.COINIT_MULTITHREADED).intValue() < 0)
            throw new IllegalStateException("COM unavailable");
        PointerByReference enumerator = new PointerByReference(), device = new PointerByReference();
        PointerByReference audio = new PointerByReference(), capture = new PointerByReference();
        PointerByReference format = new PointerByReference();
        try {
            var cls = new Guid.CLSID("{BCDE0395-E52F-467C-8E3D-C4579291692E}");
            var iid = new Guid.IID("{A95664D2-9614-4F35-A746-DE8DB63617E6}");
            if (ole.CoCreateInstance(cls, null, CLSCTX_ALL, iid, enumerator).intValue() < 0)
                throw new IllegalStateException("No audio endpoint enumerator");
            // IMMDeviceEnumerator.GetDefaultAudioEndpoint(eRender, eMultimedia), IMMDevice.Activate
            List<Output> active = outputs(enumerator.getValue());
            devices.accept(active);
            if (selected.isEmpty()) invoke(enumerator.getValue(), 4, 0, 1, device);
            else {
                if (active.stream().noneMatch(output -> output.id().equals(selected)))
                    throw new IllegalStateException("Selected output disconnected");
                invoke(enumerator.getValue(), 5, new WString(selected), device);
            }
            invoke(device.getValue(), 3, new Guid.IID("{1CB9AD4C-DBFA-4C32-B178-C2F568A703B2}"),
                    CLSCTX_ALL, null, audio);
            Pointer client = audio.getValue();
            invoke(client, 8, format); // IAudioClient.GetMixFormat
            Pointer fmt = format.getValue();
            int tag = Short.toUnsignedInt(fmt.getShort(0)), channels = fmt.getShort(2);
            int rate = fmt.getInt(4), stride = fmt.getShort(12), bits = fmt.getShort(14);
            if (tag == 0xfffe && fmt.getShort(16) >= 22) tag = fmt.getInt(24);
            boolean floats = tag == 3 && bits == 32;
            boolean pcm = tag == 1 && (bits == 16 || bits == 24 || bits == 32);
            if ((!floats && !pcm) || channels < 1 || stride != channels * (bits / 8))
                throw new IllegalStateException("Unsupported output format");
            var fft = new AudioSpectrum(rate);
            // Using the process default session alongside OpenAL can produce only
            // AUDCLNT_BUFFERFLAGS_SILENT packets even while other apps play audio.
            var session = new Guid.GUID("{F1ACCC1A-85F4-4034-A1D2-13E864C159AE}");
            invoke(client, 3, 0, LOOPBACK, 1_000_000L, 0L, fmt, session); // Initialize, 100 ms buffer
            invoke(client, 14, new Guid.IID("{C8ADBD64-E71E-48A0-A4DE-185C395CD317}"), capture);
            Pointer reader = capture.getValue();
            var data = new PointerByReference();
            var frames = new IntByReference();
            var flags = new IntByReference();
            if (!visible.getAsBoolean() || Thread.currentThread().isInterrupted()) return;
            invoke(client, 10); // Start
            publish.accept(fft);
            try {
                while (!Thread.currentThread().isInterrupted() && visible.getAsBoolean()) {
                    invoke(reader, 5, frames); // GetNextPacketSize
                    if (frames.getValue() == 0) {
                        Thread.sleep(12);
                        continue;
                    }
                    invoke(reader, 3, data, frames, flags, null, null); // GetBuffer
                    int n = frames.getValue();
                    if (n == 0) continue;
                    try {
                        boolean silent = (flags.getValue() & SILENT) != 0;
                        Pointer samples = data.getValue();
                        for (int i = 0; i < n; i++) {
                            // A signed average can cancel stereo content or bury it in empty surround channels.
                            double sample = 0;
                            if (!silent) for (int ch = 0; ch < channels; ch++) {
                                long index = (long) i * stride + (long) ch * (bits / 8);
                                double value = floats ? samples.getFloat(index) : switch (bits) {
                                    case 16 -> samples.getShort(index) / 32768.0;
                                    case 24 -> samples.getShort(index + 1) / 32768.0;
                                    default -> samples.getInt(index) / 2147483648.0;
                                };
                                if (Math.abs(value) > Math.abs(sample)) sample = value;
                            }
                            fft.sample(sample);
                        }
                    } finally {
                        invoke(reader, 4, n); // ReleaseBuffer
                    }
                }
            } finally {
                invoke(client, 11); // Stop
            }
        } finally {
            if (format.getValue() != null) ole.CoTaskMemFree(format.getValue());
            for (var ref : new PointerByReference[]{capture, audio, device, enumerator}) {
                if (ref.getValue() != null) invoke(ref.getValue(), 2); // IUnknown.Release
            }
            ole.CoUninitialize();
        }
    }
}
