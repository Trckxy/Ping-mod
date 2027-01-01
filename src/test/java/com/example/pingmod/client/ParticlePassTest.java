package com.example.pingmod.client;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import net.minecraft.client.renderer.extract.LevelExtractor;
import net.minecraft.client.renderer.feature.QuadParticleFeatureRenderer;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import net.minecraft.client.Camera;
import net.minecraft.client.particle.ParticleGroup;
import net.minecraft.client.particle.QuadParticleGroup;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.state.level.QuadParticleRenderState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;
import org.objenesis.ObjenesisStd;

import static org.junit.jupiter.api.Assertions.*;

class ParticlePassTest {
    @Test
    void onlySkipTransformForActiveCullingWithNoPreparedGroups() throws ReflectiveOperationException {
        var renderer = new QuadParticleFeatureRenderer();
        var hook = Arrays.stream(renderer.getClass().getDeclaredMethods())
            .filter(m -> m.getName().contains("pingmod$skipIdleTransform")).findFirst().orElseThrow();
        hook.setAccessible(true);
        var groups = renderer.getClass().getDeclaredField("groups");
        groups.setAccessible(true);
        boolean saved = ParticleCullingConfig.isEnabled();
        try {
            ParticleCullingConfig.setEnabled(true);
            // An empty frame needs no graphics device.
            renderer.finishPrepare(null);
            var list = (List<?>) groups.get(renderer);
            for (boolean enabled : new boolean[]{false, true}) {
                ParticleCullingConfig.setEnabled(enabled);
                for (boolean empty : new boolean[]{true, false, true}) {
                    if (empty) list.clear();
                    else list.add(null);
                    var callback = new CallbackInfo("finishPrepare", true);
                    hook.invoke(renderer, callback);
                    assertEquals(enabled && empty, callback.isCancelled());
                }
            }
        } finally {
            ParticleCullingConfig.setEnabled(saved);
        }
    }

    private static final class ViewSlot implements LocalRef<Frustum> {
        Frustum copy;
        public Frustum get() { return copy; }
        public void set(Frustum value) { copy = value; }
    }

    @Test
    void reuseOnlyCompletedParticleViewsAndResetOffset() throws ReflectiveOperationException {
        var owner = LevelExtractor.class;
        var renderer = new ObjenesisStd().newInstance(owner);
        var field = owner.getDeclaredField("pingmod$spareFrustum");
        field.setAccessible(true);
        field.set(renderer, new AtomicReference<Frustum>());
        var borrow = Arrays.stream(owner.getDeclaredMethods())
            .filter(m -> m.getName().contains("pingmod$particleView") && m.getParameterCount() == 3)
            .findFirst().orElseThrow();
        var release = Arrays.stream(owner.getDeclaredMethods())
            .filter(m -> m.getName().contains("pingmod$returnParticleView")).findFirst().orElseThrow();
        borrow.setAccessible(true);
        release.setAccessible(true);
        var camera = new Frustum(new Matrix4f(), new Matrix4f());
        int[] copies = {0};
        Operation<Frustum> original = args -> {
            copies[0]++;
            return new Frustum((Frustum) args[0]);
        };
        boolean saved = ParticleCullingConfig.isEnabled();
        try {
            ParticleCullingConfig.setEnabled(true);
            for (int i = 0; i < 1000; i++) {
                camera.prepare(i, 0, 0);
                var slot = new ViewSlot();
                var copy = (Frustum) borrow.invoke(renderer, camera, original, slot);
                assertNotSame(camera, copy);
                copy.offset(-3);
                var expected = new Frustum(camera).offset(-3);
                for (int z = -6; z <= 6; z++)
                    assertEquals(expected.pointInFrustum(i, 0, z), copy.pointInFrustum(i, 0, z));
                assertTrue(camera.pointInFrustum(i, 0, 0));
                release.invoke(renderer, null, slot);
            }
            assertEquals(1, copies[0]);
            var outer = new ViewSlot();
            var inner = new ViewSlot();
            assertNotSame(borrow.invoke(renderer, camera, original, outer),
                          borrow.invoke(renderer, camera, original, inner));
            release.invoke(renderer, null, inner);
            release.invoke(renderer, null, outer);
            ParticleCullingConfig.setEnabled(false);
            assertNotSame(outer.get(), borrow.invoke(renderer, camera, original, new ViewSlot()));
            assertEquals(3, copies[0]);
        } finally {
            ParticleCullingConfig.setEnabled(saved);
        }
    }

    private static final class Probe extends SingleQuadParticle {
        int drawn;
        int inspected;
        boolean broken;

        private Probe() { super(null, 0, 0, 0, null); }
        @Override protected Layer getLayer() { return null; }
        @Override public AABB getBoundingBox() {
            inspected++;
            if (broken) throw new IllegalStateException("Unavailable modded particle bounds");
            return super.getBoundingBox();
        }
        @Override public void extract(QuadParticleRenderState state, Camera camera, float partialTick) {
            drawn++;
        }
    }

    private static final class View extends Camera {
        boolean ready;
        Vec3 eye;
        int reads;

        @Override public boolean isInitialized() { reads++; return ready; }
        @Override public Vec3 position() { reads++; return eye; }
    }

    @Test
    void distanceCheckFollowsFrustumAndCurrentCamera() throws ReflectiveOperationException {
        var objects = new ObjenesisStd();
        var group = objects.newInstance(QuadParticleGroup.class);
        var particles = new ArrayDeque<Probe>();
        var queue = ParticleGroup.class.getDeclaredField("particles");
        queue.setAccessible(true);
        queue.set(group, particles);
        var view = objects.newInstance(View.class);
        view.eye = Vec3.ZERO;
        var frustum = new Frustum(new Matrix4f(), new Matrix4f()) {
            boolean visible;
            @Override public boolean pointInFrustum(double x, double y, double z) { return visible; }
        };
        var particle = objects.newInstance(Probe.class);
        particle.setBoundingBox(new AABB(97, 0, 0, 98, 1, 1));
        particles.add(particle);
        boolean saved = ParticleCullingConfig.isEnabled();
        int chunks = ParticleCullingConfig.getDistanceChunks();
        try {
            ParticleCullingConfig.setDistanceChunks(6);
            ParticleCullingConfig.setEnabled(true);
            group.extractRenderState(frustum, view, 0);
            assertEquals(0, particle.drawn);
            assertEquals(0, view.reads);
            particles.clear();
            for (int i = 0; i < 1000; i++) group.extractRenderState(frustum, view, 0);
            assertEquals(0, view.reads);
            particles.add(particle);
            frustum.visible = true;
            group.extractRenderState(frustum, view, 0);
            assertEquals(1, particle.drawn);
            assertEquals(0, particle.inspected);
            view.ready = true;
            group.extractRenderState(frustum, view, 0);
            assertEquals(1, particle.drawn);
            view.eye = new Vec3(1, 0, 0);
            group.extractRenderState(frustum, view, 0);
            assertEquals(2, particle.drawn);
            view.eye = Vec3.ZERO;
            ParticleCullingConfig.setEnabled(false);
            group.extractRenderState(frustum, view, 0);
            assertEquals(3, particle.drawn);
            assertEquals(2, particle.inspected);
            assertSame(particle, particles.getFirst());

            // A modded bounds lookup can fail even though vanilla can draw it.
            ParticleCullingConfig.setEnabled(true);
            particle.broken = true;
            group.extractRenderState(frustum, view, 0);
            group.extractRenderState(frustum, view, 0);
            assertEquals(5, particle.drawn);
            assertEquals(3, particle.inspected);
            assertTrue(ParticleCullingConfig.isEnabled());
            particle.broken = false;
            ParticleCullingConfig.setEnabled(false);
            ParticleCullingConfig.setEnabled(true);
            group.extractRenderState(frustum, view, 0);
            assertEquals(5, particle.drawn);
            assertEquals(4, particle.inspected);
        } finally {
            ParticleCullingConfig.setDistanceChunks(chunks);
            ParticleCullingConfig.setEnabled(saved);
        }
    }
}
