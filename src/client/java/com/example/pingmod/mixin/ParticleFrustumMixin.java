package com.example.pingmod.mixin;

import java.util.concurrent.atomic.AtomicReference;

import com.example.pingmod.client.ParticleCullingConfig;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.extract.LevelExtractor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Slice;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelExtractor.class)
abstract class ParticleFrustumMixin {
    @Unique private final AtomicReference<Frustum> pingmod$spareFrustum = new AtomicReference<>();

    // Minecraft makes this copy before checking for particles. Its copy
    // constructor delegates to set(). Keep vanilla's offset on the copy only.
    @WrapOperation(method = "extract", require = 0,
        slice = @Slice(from = @At(value = "FIELD", target = "Lnet/minecraft/client/Minecraft;particleEngine:Lnet/minecraft/client/particle/ParticleEngine;")),
        at = @At(value = "NEW", target = "(Lnet/minecraft/client/renderer/culling/Frustum;)Lnet/minecraft/client/renderer/culling/Frustum;"))
    private Frustum pingmod$particleView(Frustum source, Operation<Frustum> original,
            @Share("particleView") LocalRef<Frustum> borrowed) {
        if (!ParticleCullingConfig.isActive() || source.getClass() != Frustum.class) {
            return original.call(source);
        }
        Frustum copy = pingmod$spareFrustum.getAndSet(null);
        if (copy == null || copy == source) {
            copy = original.call(source);
        } else {
            copy.set(source);
        }
        if (copy != source && copy.getClass() == Frustum.class) borrowed.set(copy);
        return copy;
    }

    // A nested extraction gets its own copy. A failed pass never returns its view.
    @Inject(method = "extract", require = 0,
        at = @At(value = "INVOKE", shift = At.Shift.AFTER,
            target = "Lnet/minecraft/client/particle/ParticleEngine;extract(Lnet/minecraft/client/renderer/state/level/ParticlesRenderState;Lnet/minecraft/client/renderer/culling/Frustum;Lnet/minecraft/client/Camera;F)V"))
    private void pingmod$returnParticleView(CallbackInfo ci,
            @Share("particleView") LocalRef<Frustum> borrowed) {
        Frustum copy = borrowed.get();
        if (copy != null) pingmod$spareFrustum.set(copy);
    }
}
