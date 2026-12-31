package com.example.pingmod.client;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import com.mojang.renderpearl.api.buffers.GpuBuffer;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import net.minecraft.client.renderer.chunk.SectionMesh;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.client.renderer.chunk.VisibilitySet;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.state.OptionsRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;
import org.objenesis.ObjenesisStd;

import static org.junit.jupiter.api.Assertions.*;

class TerrainPassTest {
    // A pending buffer is enough to observe lookup order without a GPU or window.
    private static class Probe extends SectionRenderDispatcher {
        List<ChunkSectionLayer> lookups;
        boolean locked;
        SectionMesh pending;
        RenderSectionBufferSlice ready;

        private Probe() { super(null, null, null, null); }
        @Override public void lock() { assertFalse(locked); locked = true; }
        @Override public void unlock() { assertTrue(locked); locked = false; }
        @Override public RenderSectionBufferSlice getRenderSectionSlice(SectionMesh mesh, ChunkSectionLayer layer) {
            assertTrue(locked);
            lookups.add(layer);
            return mesh == pending ? null : ready;
        }
    }

    private static void set(Object instance, String name, Object value) throws ReflectiveOperationException {
        var field = instance.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(instance, value);
    }

    private static SectionRenderDispatcher.RenderSection wall(ObjenesisStd allocator, int x, int z)
            throws ReflectiveOperationException {
        var section = allocator.newInstance(SectionRenderDispatcher.RenderSection.class);
        var mesh = allocator.newInstance(CompiledSectionMesh.class);
        set(mesh, "draws", Map.of(ChunkSectionLayer.SOLID, new SectionMesh.SectionDraw(6, null, false)));
        set(mesh, "visibilitySet", new VisibilitySet());
        set(section, "sectionMesh", new AtomicReference<>(mesh));
        set(section, "bb", new AABB(x, 0, z, x + 16, 16, z + 16));
        return section;
    }

    @Test
    void skipOnlyShadowsContainedByAReadyWallInThisPass() throws ReflectiveOperationException {
        var allocator = new ObjenesisStd();
        var probe = allocator.newInstance(Probe.class);
        probe.lookups = new ArrayList<>();
        // Only buffer presence is needed. Any real GPU operation would fail this test.
        var buffer = (GpuBuffer) Proxy.newProxyInstance(GpuBuffer.class.getClassLoader(),
            new Class<?>[]{GpuBuffer.class}, (proxy, method, args) -> { throw new AssertionError(method); });
        probe.ready = new SectionRenderDispatcher.RenderSectionBufferSlice(buffer, 0, null, 0);
        var camera = allocator.newInstance(CameraRenderState.class);
        camera.initialized = camera.smartCull = true;
        camera.pos = new Vec3(8, 8, 8);
        camera.projectionMatrix = new Matrix4f().perspective(1f, 1f, 0.05f, 500f);
        camera.cullFrustum = allocator.newInstance(Frustum.class);
        var near = wall(allocator, 0, 16);
        var far = wall(allocator, 0, 48);
        var side = wall(allocator, 16, 48);
        var culling = new CameraBlockCulling();
        probe.lock();
        try {
            for (boolean pending : new boolean[]{false, true, false}) {
                probe.pending = pending ? near.getSectionMesh() : null;
                probe.lookups.clear();
                assertTrue(culling.begin(camera, 2000, 300));
                culling.collect(List.of(near, far, side), probe);
                assertEquals(pending ? 3 : 2, probe.lookups.size());
                assertEquals(!pending, culling.hidden(new AABB(0, 0, 64, 16, 16, 80)));
                assertTrue(culling.hidden(new AABB(0, 0, 160, 16, 16, 176)));
            }
        } finally {
            probe.unlock();
        }
    }

    @Test
    void terrainPassRespectsDrawOrderAndMissingBuffers() throws ReflectiveOperationException {
        var allocator = new ObjenesisStd();
        var renderer = allocator.newInstance(LevelRenderer.class);
        var probe = allocator.newInstance(Probe.class);
        probe.lookups = new ArrayList<>();
        var state = allocator.newInstance(LevelRenderState.class);
        var camera = allocator.newInstance(CameraRenderState.class);
        state.cameraRenderState = camera;
        camera.initialized = camera.smartCull = true;
        camera.pos = Vec3.ZERO;
        camera.projectionMatrix = new Matrix4f().perspective(1f, 1f, 0.05f, 500f);
        camera.cullFrustum = allocator.newInstance(Frustum.class);
        var section = allocator.newInstance(SectionRenderDispatcher.RenderSection.class);
        var draws = new EnumMap<ChunkSectionLayer, SectionMesh.SectionDraw>(ChunkSectionLayer.class);
        var mesh = allocator.newInstance(CompiledSectionMesh.class);
        set(mesh, "draws", draws);
        set(section, "sectionMesh", new AtomicReference<>(mesh));
        set(section, "bb", new AABB(160, 0, 0, 176, 16, 16));
        set(section, "renderOrigin", new BlockPos.MutableBlockPos(160, 0, 0));
        var visible = new ObjectArrayList<SectionRenderDispatcher.RenderSection>();
        visible.add(section);
        set(renderer, "visibleSections", visible);
        set(renderer, "levelRenderState", state);
        set(renderer, "optionsRenderState", allocator.newInstance(OptionsRenderState.class));
        set(renderer, "sectionRenderDispatcher", probe);
        var walls = LevelRenderer.class.getDeclaredField("pingmod$culling");
        walls.setAccessible(true);

        var pass = LevelRenderer.class.getDeclaredMethod("extractSectionDrawGroups", boolean.class, List.class, Map.class);
        pass.setAccessible(true);
        boolean saved = VisibilityConfig.isCameraBlockCullingEnabled();
        try {
            for (boolean enabled : new boolean[]{false, true, false, true}) {
                Object firstPass = null;
                VisibilityConfig.setCameraBlockCullingEnabled(enabled);
                for (int mask = 0; mask < 8; mask++) {
                    draws.clear();
                    probe.lookups.clear();
                    var expected = new ArrayList<ChunkSectionLayer>();
                    for (var layer : ChunkSectionLayer.values()) {
                        boolean present = (mask & (1 << layer.ordinal())) != 0;
                        if (present) draws.put(layer, new SectionMesh.SectionDraw(6, null, layer.translucent()));
                        if (present || !enabled) expected.add(layer);
                    }
                    pass.invoke(renderer, false, List.of(), Map.of());
                    if (enabled) {
                        if (mask == 0) firstPass = walls.get(renderer);
                        assertNotNull(firstPass);
                        assertSame(firstPass, walls.get(renderer));
                    } else {
                        assertNull(walls.get(renderer));
                    }
                    assertFalse(probe.locked);
                    assertEquals(expected, probe.lookups, "mask=" + mask + ", enabled=" + enabled);
                    assertEquals(1, visible.size());
                    assertSame(section, visible.getFirst());
                }
            }
        } finally {
            VisibilityConfig.setCameraBlockCullingEnabled(saved);
        }
    }

    @Test
    void publishOnlyWhenEveryDrawHasBothBuffers() throws ReflectiveOperationException {
        var allocator = new ObjenesisStd();
        var dispatcher = allocator.newInstance(SectionRenderDispatcher.class);
        var section = allocator.newInstance(SectionRenderDispatcher.RenderSection.class);
        var updates = new AtomicInteger();
        set(dispatcher, "onSectionMeshUpdate", (Consumer<Object>) ignored -> updates.incrementAndGet());
        set(dispatcher, "chunkUberBuffers", Map.of());
        set(section, "this$0", dispatcher);
        var current = new AtomicReference<SectionMesh>();
        set(section, "sectionMesh", current);
        var check = section.getClass().getDeclaredMethod("checkSectionMesh", CompiledSectionMesh.class);
        check.setAccessible(true);
        var flags = VisibilityConfig.class.getDeclaredField("appliedFlags");
        var six = VisibilityConfig.class.getDeclaredField("SIX_FACE");
        flags.setAccessible(true);
        six.setAccessible(true);
        int saved = flags.getInt(null);
        try {
            for (int mode : new int[]{0, six.getInt(null), 0}) {
                flags.setInt(null, mode);
                for (int mask = 1; mask < 8; mask++) {
                    var mesh = allocator.newInstance(CompiledSectionMesh.class);
                    var draws = new EnumMap<ChunkSectionLayer, SectionMesh.SectionDraw>(ChunkSectionLayer.class);
                    var vertices = new EnumMap<ChunkSectionLayer, AtomicBoolean>(ChunkSectionLayer.class);
                    var indices = new EnumMap<ChunkSectionLayer, AtomicBoolean>(ChunkSectionLayer.class);
                    for (var layer : ChunkSectionLayer.values()) {
                        if ((mask & (1 << layer.ordinal())) == 0) continue;
                        draws.put(layer, new SectionMesh.SectionDraw(6, null, true));
                        vertices.put(layer, new AtomicBoolean());
                        indices.put(layer, new AtomicBoolean());
                    }
                    set(mesh, "draws", draws);
                    set(mesh, "vertexBufferUploaded", vertices);
                    set(mesh, "indexBufferUploaded", indices);
                    for (int ready = 0; ready < 64; ready++) {
                        SectionMesh previous = (from, to) -> true;
                        current.set(previous);
                        updates.set(0);
                        for (var layer : draws.keySet()) {
                            vertices.get(layer).set((ready & (1 << layer.ordinal())) != 0);
                            indices.get(layer).set((ready & (8 << layer.ordinal())) != 0);
                        }
                        boolean complete = (ready & (ready >> 3) & mask) == mask;
                        check.invoke(section, mesh);
                        check.invoke(section, mesh);
                        assertSame(complete ? mesh : previous, current.get());
                        assertEquals(complete ? 1 : 0, updates.get());
                    }
                }
            }
        } finally {
            flags.setInt(null, saved);
        }
    }
}
