package com.example.pingmod.mixin;

import java.util.concurrent.atomic.AtomicBoolean;

import com.example.pingmod.PingMod;
import com.example.pingmod.client.BlockEntityOcclusionCheck;
import com.example.pingmod.client.VisibilityConfig;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;

@Mixin(BlockEntityRenderDispatcher.class)
abstract class BlockEntityRenderMixin {
    private static final AtomicBoolean WARNED_ABOUT_BLOCK_ENTITY_VISIBILITY_FAILURE = new AtomicBoolean();

    // Extend the existing decision, before state allocation. Keep vanilla's
    // distance rejection and avoid a cancellable callback per block entity.
    @ModifyExpressionValue(
        require = 0,
        method = "tryExtractRenderState(Lnet/minecraft/world/level/block/entity/BlockEntity;FLnet/minecraft/client/renderer/feature/ModelFeatureRenderer$CrumblingOverlay;Z)Lnet/minecraft/client/renderer/blockentity/state/BlockEntityRenderState;",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/blockentity/BlockEntityRenderer;shouldRender(Lnet/minecraft/world/level/block/entity/BlockEntity;Lnet/minecraft/world/phys/Vec3;)Z")
    )
    private boolean pingmod$hideCoveredBlockEntities(
        boolean visible,
        BlockEntity blockEntity,
        float tickProgress,
        ModelFeatureRenderer.CrumblingOverlay breakProgress,
        boolean globallyRendered
    ) {
        if (!visible || globallyRendered || breakProgress != null || !VisibilityConfig.isBlockEntityCullingEnabled()) {
            return visible;
        }
        try {
            return !BlockEntityOcclusionCheck.isFullyOccluded(blockEntity);
        } catch (RuntimeException | IncompatibleClassChangeError exception) {
            BlockEntityOcclusionCheck.pauseAfterFailure();
            if (WARNED_ABOUT_BLOCK_ENTITY_VISIBILITY_FAILURE.compareAndSet(false, true)) {
                PingMod.LOGGER.warn("Covered block-entity check failed; rendering block entities normally as a fallback.", exception);
            }
            return true;
        }
    }
}

