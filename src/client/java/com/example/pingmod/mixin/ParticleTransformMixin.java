package com.example.pingmod.mixin;

import java.util.List;
import com.example.pingmod.client.ParticleCullingConfig;
import net.minecraft.client.renderer.feature.QuadParticleFeatureRenderer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(QuadParticleFeatureRenderer.class)
abstract class ParticleTransformMixin {
    @Shadow @Final private List<?> groups;

    // The dispatcher finishes every renderer, even with no submissions.
    // Only executeGroup reads this transform, and it always needs a prepared group.
    @Inject(method = "finishPrepare", require = 0, cancellable = true,
        at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/systems/RenderSystem;getDynamicUniforms()Lnet/minecraft/client/renderer/DynamicGpuData;"))
    private void pingmod$skipIdleTransform(CallbackInfo ci) {
        if (ParticleCullingConfig.isActive() && groups.isEmpty()) ci.cancel();
    }
}
