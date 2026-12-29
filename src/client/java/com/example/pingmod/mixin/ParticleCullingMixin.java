package com.example.pingmod.mixin;

import com.example.pingmod.client.ParticleCullingConfig;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import net.minecraft.client.Camera;
import net.minecraft.client.particle.QuadParticleGroup;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.renderer.state.level.QuadParticleRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(QuadParticleGroup.class)
abstract class ParticleCullingMixin {
    // Vanilla has already checked the frustum. Gate the virtual call itself,
    // including overrides, without a cancellable callback on each particle.
    @WrapWithCondition(method = "extractRenderState", require = 0,
        at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/particle/SingleQuadParticle;extract(Lnet/minecraft/client/renderer/state/level/QuadParticleRenderState;Lnet/minecraft/client/Camera;F)V"))
    private boolean pingmod$drawParticle(SingleQuadParticle particle,
            QuadParticleRenderState state, Camera camera, float partialTick) {
        return !ParticleCullingConfig.shouldCull(particle, camera);
    }
}
