package com.example.pingmod.client;

import java.util.ArrayDeque;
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

        @Override public boolean isInitialized() { return ready; }
        @Override public Vec3 position() { return eye; }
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
