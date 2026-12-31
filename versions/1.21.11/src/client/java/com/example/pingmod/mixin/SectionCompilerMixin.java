package com.example.pingmod.mixin;

import java.util.concurrent.atomic.AtomicBoolean;

import com.example.pingmod.PingMod;
import com.example.pingmod.client.VisibilityConfig;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.blaze3d.vertex.VertexSorting;
import net.minecraft.client.renderer.SectionBufferBuilderPack;
import net.minecraft.client.renderer.chunk.RenderSectionRegion;
import net.minecraft.client.renderer.chunk.SectionCompiler;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(SectionCompiler.class)
abstract class SectionCompilerMixin {
    private static final AtomicBoolean WARNED_ABOUT_VISIBILITY_FAILURE = new AtomicBoolean();

    @WrapMethod(method = "compile")
    private SectionCompiler.Results pingmod$compile(
        SectionPos sectionPos, RenderSectionRegion region, VertexSorting vertexSorting,
        SectionBufferBuilderPack builders, Operation<SectionCompiler.Results> original
    ) {
        // Use one snapshot for the whole section, including recursive compiles.
        try {
            try {
                VisibilityConfig.beginCompile(region, sectionPos,
                    VisibilityConfig.isSectionRenderCacheEnabled(), VisibilityConfig.isSixFaceBlockCheckEnabled());
            } catch (RuntimeException | IncompatibleClassChangeError failure) {
                pingmod$skipChecks(failure);
            }
            return original.call(sectionPos, region, vertexSorting, builders);
        } finally {
            VisibilityConfig.endCompile();
        }
    }

    // Indigo redirects getRenderShape. Filter its result without competing
    // for the call or invoking either renderer a second time.
    @ModifyExpressionValue(
        method = "compile",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/block/state/BlockState;getRenderShape()Lnet/minecraft/world/level/block/RenderShape;"
        ),
        require = 0
    )
    private RenderShape pingmod$avoidCoveredModelCollection(RenderShape renderShape,
            @Local(ordinal = 0) BlockState state) {
        if (renderShape != RenderShape.MODEL) {
            return renderShape;
        }

        try {
            if (VisibilityConfig.isCurrentBlockCovered(state)) {
                return RenderShape.INVISIBLE;
            }
        } catch (RuntimeException | IncompatibleClassChangeError failure) {
            pingmod$skipChecks(failure);
        }
        return renderShape;
    }

    private static void pingmod$skipChecks(Throwable failure) {
        VisibilityConfig.skipCurrentCompileChecks();
        if (WARNED_ABOUT_VISIBILITY_FAILURE.compareAndSet(false, true)) {
            PingMod.LOGGER.warn("Section check failed. Using normal rendering for this section.", failure);
        }
    }

    @Redirect(
        method = "compile",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/chunk/RenderSectionRegion;getBlockState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;"
        ),
        require = 0
    )
    private BlockState pingmod$reusePrefetchedBlockState(RenderSectionRegion region, BlockPos pos) {
        return VisibilityConfig.getCompileBlockState(region, pos);
    }

}
