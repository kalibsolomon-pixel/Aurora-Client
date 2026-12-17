package com.aurora.client.media;

import com.sun.jna.Function;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.Guid;
import com.sun.jna.platform.win32.Ole32;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.ptr.PointerByReference;

/**
 * Shared-mode WASAPI loopback of the default render endpoint. No input endpoint,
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

    static void run(java.util.function.BooleanSupplier visible, java.util.function.Consumer<AudioSpectrum> publish) throws InterruptedException {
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
            invoke(enumerator.getValue(), 4, 0, 1, device);
            invoke(device.getValue(), 3, new Guid.IID("{1CB9AD4C-DBFA-4C32-B178-C2F568A703B2}"),
                    CLSCTX_ALL, null, audio);
            Pointer client = audio.getValue();
            invoke(client, 8, format); // IAudioClient.GetMixFormat
            Pointer fmt = format.getValue();
            int tag = Short.toUnsignedInt(fmt.getShort(0)), channels = fmt.getShort(2);
            int rate = fmt.getInt(4), stride = fmt.getShort(12), bits = fmt.getShort(14);
            if (tag == 0xfffe && fmt.getShort(16) >= 22) tag = fmt.getInt(24);
            boolean floats = tag == 3 && bits == 32;
            if ((!floats && !(tag == 1 && bits == 16)) || channels < 1 || stride != channels * (bits / 8))
                throw new IllegalStateException("Unsupported output format");
            var fft = new AudioSpectrum(rate);
            invoke(client, 3, 0, LOOPBACK, 1_000_000L, 0L, fmt, null); // Initialize, 100 ms buffer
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
                            double sum = 0;
                            if (!silent) for (int ch = 0; ch < channels; ch++) {
                                long index = (long) i * channels + ch;
                                sum += floats ? samples.getFloat(index * 4) : samples.getShort(index * 2) / 32768.0;
                            }
                            fft.sample(sum / channels);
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
