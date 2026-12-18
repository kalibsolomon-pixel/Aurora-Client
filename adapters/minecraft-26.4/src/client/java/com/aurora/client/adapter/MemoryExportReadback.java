package com.aurora.client.adapter;

import com.aurora.client.AuroraClient;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.textures.GpuTexture;

import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.function.Consumer;

/**
 * Pooled bulk GPU readback for Memory video export on Minecraft 26.4.
 * Reuses staging {@link GpuBuffer}s across frames and bulk-copies the raw
 * bottom-to-top RGBA bytes straight into a caller-owned buffer on the render
 * thread, avoiding per-frame buffer allocations and pixel-by-pixel Java loops.
 */
public final class MemoryExportReadback implements AutoCloseable {
    private static final int BYTES_PER_PIXEL = 4;

    private final int width;
    private final int height;
    private final int byteSize;
    private final Deque<GpuBuffer> pool = new ArrayDeque<>();
    private boolean closed;

    public MemoryExportReadback(int width, int height) {
        this.width = width;
        this.height = height;
        this.byteSize = width * height * BYTES_PER_PIXEL;
    }

    /**
     * Schedules an asynchronous copy of {@code target}'s color texture into a
     * pooled staging buffer. When the GPU fence completes, copies the raw
     * bottom-to-top RGBA bytes into {@code dst} and invokes {@code onComplete}
     * with {@code true} on success or {@code false} if closed or failed.
     */
    public boolean readback(RenderTarget target, byte[] dst, Consumer<Boolean> onComplete) {
        if (closed || target.width != width || target.height != height || dst.length < byteSize) {
            return false;
        }
        GpuTexture color = target.getColorTexture();
        if (color == null || color.getFormat().blockSize() != BYTES_PER_PIXEL) {
            return false;
        }
        GpuDevice device = RenderSystem.getDevice();
        GpuBuffer buffer = pool.pollFirst();
        if (buffer == null) {
            buffer = device.createBuffer(() -> "Aurora memory export",
                    GpuBuffer.USAGE_COPY_DST | GpuBuffer.USAGE_MAP_READ, byteSize);
        }
        GpuBuffer staging = buffer;
        try {
            device.createCommandEncoder().copyTextureToBuffer(color, staging, 0L, 0);
            com.mojang.blaze3d.systems.RenderSystem.queueFencedTask(() -> {
                if (closed) {
                    staging.close();
                    onComplete.accept(false);
                    return;
                }
                boolean ok = false;
                try (GpuBufferSlice.MappedView view = staging.map(true, false)) {
                    ByteBuffer data = view.data();
                    if (data.capacity() >= byteSize) {
                        data.position(0);
                        data.get(dst, 0, byteSize);
                        ok = true;
                    }
                } catch (RuntimeException e) {
                    AuroraClient.LOGGER.warn("Memory could not map an export frame buffer", e);
                } finally {
                    recycle(staging);
                }
                onComplete.accept(ok);
            });
            return true;
        } catch (RuntimeException e) {
            recycle(staging);
            throw e;
        }
    }

    private void recycle(GpuBuffer buffer) {
        if (closed) {
            buffer.close();
        } else {
            pool.addFirst(buffer);
        }
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        GpuBuffer buffer;
        while ((buffer = pool.pollFirst()) != null) {
            buffer.close();
        }
    }
}
