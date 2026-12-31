package com.example.pingmod.mixin;

import com.example.pingmod.client.VisibilityConfig;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher.RenderSection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(RenderSection.class)
abstract class SectionUploadMixin {
    // checkSectionMesh only iterates this array. Keep every layer in vanilla
    // order and let Minecraft read the live vertex and index flags each time.
    @Unique private static final ChunkSectionLayer[] PINGMOD_UPLOAD_LAYERS = ChunkSectionLayer.values();

    @WrapOperation(method = "checkSectionMesh", require = 0,
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/chunk/ChunkSectionLayer;values()[Lnet/minecraft/client/renderer/chunk/ChunkSectionLayer;"))
    private ChunkSectionLayer[] pingmod$uploadLayers(Operation<ChunkSectionLayer[]> original) {
        return VisibilityConfig.areCompileOptimizationsEnabled() ? PINGMOD_UPLOAD_LAYERS : original.call();
    }
}
