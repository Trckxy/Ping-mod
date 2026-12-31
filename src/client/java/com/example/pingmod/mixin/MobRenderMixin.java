package com.example.pingmod.mixin;

import com.example.pingmod.PingMod;
import com.example.pingmod.client.MobOcclusionCheck;
import com.example.pingmod.client.VisibilityConfig;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.extract.LevelExtractor;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;

@Mixin(LevelExtractor.class)
abstract class MobRenderMixin {
    // Wait for vanilla's section visibility check before spending the raycast budget.
    @ModifyReturnValue(
        require = 0,
        method = "isEntityVisible(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/client/renderer/culling/Frustum;DDDFJ)Z",
        at = @At("RETURN")
    )
    private boolean pingmod$hideOccludedMobs(
        boolean visible,
        Entity entity,
        Frustum frustum,
        double cameraX,
        double cameraY,
        double cameraZ,
        float partialTicks,
        long chunkFadeDuration
    ) {
        if (!visible || !VisibilityConfig.isMobOcclusionEnabled()) {
            return visible;
        }

        try {
            return !MobOcclusionCheck.isFullyOccluded(entity, cameraX, cameraY, cameraZ);
        } catch (RuntimeException | IncompatibleClassChangeError exception) {
            if (MobOcclusionCheck.disableAfterFailure()) {
                PingMod.LOGGER.warn("Mob occlusion check failed; disabling mob occlusion for this session and rendering mobs normally.", exception);
            }
            return visible;
        }
    }
}
