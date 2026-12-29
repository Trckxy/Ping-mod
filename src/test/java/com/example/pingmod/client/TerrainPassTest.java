package com.example.pingmod.client;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import net.minecraft.client.renderer.chunk.SectionMesh;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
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

        private Probe() { super(null, null, null, null); }
        @Override public void lock() { assertFalse(locked); locked = true; }
        @Override public void unlock() { assertTrue(locked); locked = false; }
        @Override public RenderSectionBufferSlice getRenderSectionSlice(SectionMesh mesh, ChunkSectionLayer layer) {
            assertTrue(locked);
            lookups.add(layer);
            return null;
        }
    }

    private static void set(Object instance, String name, Object value) throws ReflectiveOperationException {
        var field = instance.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(instance, value);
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
        set(renderer, "pingmod$culling", new CameraBlockCulling());

        var pass = LevelRenderer.class.getDeclaredMethod("extractSectionDrawGroups", boolean.class, List.class, Map.class);
        pass.setAccessible(true);
        boolean saved = VisibilityConfig.isCameraBlockCullingEnabled();
        try {
            for (boolean enabled : new boolean[]{false, true, false}) {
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
}
