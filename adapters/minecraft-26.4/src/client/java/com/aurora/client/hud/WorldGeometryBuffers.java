package com.aurora.client.hud;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.CompactVectorArray;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.pipeline.IndexType;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import net.minecraft.client.renderer.RenderPassLayouts;
import net.minecraft.client.renderer.rendertype.PreparedRenderType;
import net.minecraft.client.renderer.rendertype.RenderType;

import java.util.Arrays;

/**
 * Immediate world overlays through 26.4's transient GPU memory and render-pass APIs.
 *
 * <p>Uses per-slot reused {@link ByteBufferBuilder}s and RenderPearl's built-in
 * {@code transientMemory().allocateStaging(...)} ring (persistently mapped on both OpenGL
 * and Vulkan, avoiding Vulkan transfer command buffers and mid-frame barriers) instead of
 * maintaining three {@code StagedVertexBuffer} pools with per-frame GPU fences and
 * buffer-pool recycling.
 */
public final class WorldGeometryBuffers implements AutoCloseable {
    private static WorldGeometryBuffers instance;

    private RenderType[] types = new RenderType[4];
    private PreparedRenderType[] prepared = new PreparedRenderType[4];
    private ByteBufferBuilder[] slotBuffers = new ByteBufferBuilder[4];
    private BufferBuilder[] builders = new BufferBuilder[4];
    private MeshData[] meshes = new MeshData[4];
    private GpuBufferSlice[] vertexSlices = new GpuBufferSlice[4];
    private PrimitiveTopology[] seqTopologies = new PrimitiveTopology[4];
    private GpuBuffer[] indexBuffers = new GpuBuffer[4];
    private IndexType[] indexTypes = new IndexType[4];
    private int[] indexCounts = new int[4];
    private int[] firstIndices = new int[4];
    private ByteBufferBuilder sortScratch;
    private int used;
    private int depth;

    private WorldGeometryBuffers() {}

    public static WorldGeometryBuffers begin(com.aurora.client.adapter.NativeWorld ctx) {
        if (instance == null) instance = new WorldGeometryBuffers();
        instance.depth++;
        return instance;
    }

    VertexConsumer getBuffer(RenderType type) {
        for (int i = 0; i < used; i++) {
            if (types[i] == type) return builders[i];
        }
        if (used == types.length) {
            int next = used * 2;
            types = Arrays.copyOf(types, next);
            prepared = Arrays.copyOf(prepared, next);
            slotBuffers = Arrays.copyOf(slotBuffers, next);
            builders = Arrays.copyOf(builders, next);
            meshes = Arrays.copyOf(meshes, next);
            vertexSlices = Arrays.copyOf(vertexSlices, next);
            seqTopologies = Arrays.copyOf(seqTopologies, next);
            indexBuffers = Arrays.copyOf(indexBuffers, next);
            indexTypes = Arrays.copyOf(indexTypes, next);
            indexCounts = Arrays.copyOf(indexCounts, next);
            firstIndices = Arrays.copyOf(firstIndices, next);
        }
        ByteBufferBuilder buf = slotBuffers[used];
        if (buf == null) {
            buf = new ByteBufferBuilder(used == 0 ? 16384 : 4096);
            slotBuffers[used] = buf;
        }
        PreparedRenderType ready = type.prepare();
        BufferBuilder builder = new BufferBuilder(buf, type.primitiveTopology(), type.format());
        types[used] = type;
        prepared[used] = ready;
        builders[used] = builder;
        used++;
        return builder;
    }

    private static final SequentialIndexBuffers.Source<PrimitiveTopology, GpuBuffer, IndexType> SEQUENTIAL_SOURCE =
            new SequentialIndexBuffers.Source<>() {
                @Override public void ensureCapacity(PrimitiveTopology topology, int indexCount) {
                    RenderSystem.getSequentialBuffer(topology).getBuffer(indexCount);
                }
                @Override public GpuBuffer currentBuffer(PrimitiveTopology topology, int indexCount) {
                    return RenderSystem.getSequentialBuffer(topology).getBuffer(indexCount);
                }
                @Override public IndexType currentType(PrimitiveTopology topology) {
                    return RenderSystem.getSequentialBuffer(topology).type();
                }
            };

    @Override public void close() {
        if (depth > 0 && --depth > 0) return;
        if (used == 0) return;
        boolean usedSort = false;
        boolean sortCompleted = false;
        try {
            var encoder = RenderSystem.getDevice().createCommandEncoder();
            var transientMem = encoder.transientMemory();
            int drawable = 0;
            boolean hasSequential = false;
            for (int i = 0; i < used; i++) {
                MeshData mesh = builders[i].build();
                builders[i] = null; // marks slotBuffer[i] as built so finally can safely clear() vs close()
                meshes[i] = mesh;
                if (mesh == null) continue;
                MeshData.DrawState state = mesh.drawState();
                int idxCount = state.indexCount();
                if (idxCount <= 0) continue;

                vertexSlices[i] = uploadStaging(transientMem, mesh.vertexBuffer(), 16L, GpuBuffer.USAGE_VERTEX);
                if (types[i].sortOnUpload() && state.primitiveTopology() == PrimitiveTopology.QUADS) {
                    if (sortScratch == null) sortScratch = new ByteBufferBuilder(4096);
                    usedSort = true;
                    sortCompleted = false;
                    CompactVectorArray centroids = new CompactVectorArray(state.vertexCount() / 4);
                    MeshData.decodeQuadCentroids(mesh.vertexBuffer(), state.vertexCount(), types[i].format(), centroids, 0);
                    MeshData.SortState sortState = new MeshData.SortState(centroids, state.indexType());
                    try (ByteBufferBuilder.Result sorted = sortState.buildSortedIndexBuffer(
                            sortScratch, RenderSystem.getProjectionType().vertexSorting())) {
                        GpuBufferSlice idxSlice = uploadStaging(transientMem, sorted.byteBuffer(), 4L, GpuBuffer.USAGE_INDEX);
                        indexBuffers[i] = idxSlice.buffer();
                        indexTypes[i] = state.indexType();
                        firstIndices[i] = (int) (idxSlice.offset() / state.indexType().bytes);
                    }
                    sortCompleted = true;
                    seqTopologies[i] = null;
                } else {
                    seqTopologies[i] = state.primitiveTopology();
                    firstIndices[i] = 0;
                    hasSequential = true;
                }
                indexCounts[i] = idxCount;
                drawable++;
            }
            if (drawable == 0) return;

            // Two-phase sequential resolution: grow shared AutoStorageIndexBuffers for all slots
            // first, then capture final buffer handles and index types so a larger later slot
            // never invalidates an earlier slot's handle.
            if (hasSequential) {
                SequentialIndexBuffers.resolve(seqTopologies, indexCounts, used,
                        SEQUENTIAL_SOURCE, indexBuffers, indexTypes);
            }

            var target = com.aurora.client.adapter.NativeUi.mainTarget(net.minecraft.client.Minecraft.getInstance());
            try (var pass = encoder.createRenderPass(
                    () -> "Aurora world overlays", RenderPassLayouts.COLOR_DEPTH,
                    target.getColorTextureView(), java.util.Optional.empty(),
                    target.getDepthTextureView(), java.util.OptionalDouble.empty())) {
                RenderSystem.bindDefaultUniforms(pass);
                var subpass = pass.activeSubpass();
                for (int i = 0; i < used; i++) {
                    GpuBufferSlice vSlice = vertexSlices[i];
                    if (vSlice == null) continue;
                    PreparedRenderType ready = prepared[i];
                    RenderPipeline pipeline = ready.pipelineProvider().apply(null);
                    pass.setPipeline(RenderSystem.getCompiledPipeline(pipeline, subpass));
                    pass.setUniform("DynamicTransforms", ready.dynamicTransforms());
                    pass.setVertexBuffer(0, vSlice);
                    var textures = ready.textures();
                    for (int t = 0, tn = textures.size(); t < tn; t++) {
                        PreparedRenderType.Texture tex = textures.get(t);
                        pass.setUniform(tex.name(), tex.textureView(), tex.sampler());
                    }
                    pass.setIndexBuffer(indexBuffers[i], indexTypes[i]);
                    pass.drawIndexed(indexCounts[i], 1, firstIndices[i], 0, 0);
                }
            }
        } finally {
            for (int i = 0; i < used; i++) {
                if (meshes[i] != null) {
                    meshes[i].close();
                    meshes[i] = null;
                }
                if (slotBuffers[i] != null) {
                    if (builders[i] == null) {
                        slotBuffers[i].clear();
                    } else {
                        // Unbuilt slot after an earlier exception: discard instead of leaking stale vertices.
                        slotBuffers[i].close();
                        slotBuffers[i] = null;
                    }
                }
                types[i] = null;
                prepared[i] = null;
                builders[i] = null;
                vertexSlices[i] = null;
                seqTopologies[i] = null;
                indexBuffers[i] = null;
                indexTypes[i] = null;
                indexCounts[i] = 0;
                firstIndices[i] = 0;
            }
            if (usedSort && sortScratch != null) {
                if (sortCompleted) {
                    sortScratch.clear();
                } else {
                    sortScratch.close();
                    sortScratch = null;
                }
            }
            used = 0;
        }
    }

    /**
     * Copies directly into RenderPearl's persistently-mapped transient staging ring
     * (which carries {@code VERTEX_BUFFER | INDEX_BUFFER} usage on both Vulkan and OpenGL),
     * avoiding {@code uploadGpu}'s Vulkan transfer command buffer + mid-frame memory barrier
     * and {@code List.of(...)} wrapper allocation.
     */
    private static GpuBufferSlice uploadStaging(com.mojang.renderpearl.api.buffers.TransientMemory mem,
                                                java.nio.ByteBuffer src, long alignment, int usage) {
        try (GpuBufferSlice.MappedView view = mem.allocateStaging(src.remaining(), alignment, usage)) {
            org.lwjgl.system.MemoryUtil.memCopy(src, view.data());
            return view.slice();
        }
    }

    /** TransientMemory recycles automatically at submission boundaries; no per-frame pool drain needed. */
    public static boolean hasFrameEndWork() { return false; }

    public static void frameEnd() {}

    public static void shutdown() {
        WorldGeometryBuffers self = instance;
        if (self != null) {
            for (ByteBufferBuilder buf : self.slotBuffers) {
                if (buf != null) buf.close();
            }
            if (self.sortScratch != null) self.sortScratch.close();
        }
        instance = null;
    }
}
