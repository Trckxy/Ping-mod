package com.example.pingmod.mixin;

import com.example.pingmod.PingMod;
import com.example.pingmod.client.CameraBlockCulling;
import com.example.pingmod.client.VisibilityConfig;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import net.minecraft.client.renderer.chunk.SectionMesh;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher.RenderSection;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(LevelRenderer.class)
abstract class CameraBlockCullingMixin {
    @Shadow @Final private LevelRenderState levelRenderState;
    @Unique private static final ChunkSectionLayer[] PINGMOD_NO_LAYERS = new ChunkSectionLayer[0];
    @Unique private final CameraBlockCulling pingmod$culling = new CameraBlockCulling();
    @Unique private boolean pingmod$active;
    @Unique private boolean pingmod$failed;

    @Inject(method = "extractSectionDrawGroups", at = @At("HEAD"), require = 0)
    private void pingmod$beginTerrain(CallbackInfoReturnable<Integer> ci) {
        pingmod$active = !pingmod$failed && VisibilityConfig.isCameraBlockCullingEnabled()
            && pingmod$culling.begin(levelRenderState.cameraRenderState);
    }

    // Filter only this pass's terrain layers. Never remove sections from the
    // shared visible list, compilation queue or block entity extraction.
    @ModifyExpressionValue(method = "extractSectionDrawGroups", require = 0,
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/chunk/ChunkSectionLayer;values()[Lnet/minecraft/client/renderer/chunk/ChunkSectionLayer;"))
    private ChunkSectionLayer[] pingmod$selectTerrain(ChunkSectionLayer[] layers,
            @Local RenderSection section, @Local SectionMesh mesh) {
        if (!pingmod$active) return layers;
        if (mesh == CompiledSectionMesh.EMPTY || mesh == CompiledSectionMesh.UNCOMPILED) return PINGMOD_NO_LAYERS;
        if (!(mesh instanceof CompiledSectionMesh)) return layers;
        try {
            if (pingmod$culling.hidden(section.getBoundingBox())) {
                return PINGMOD_NO_LAYERS;
            }
        } catch (RuntimeException e) {
            pingmod$disableCulling(e);
        }
        return layers;
    }

    // Vanilla queries fade once, after finding a drawable buffer for the first layer.
    @ModifyExpressionValue(method = "extractSectionDrawGroups", require = 0,
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/chunk/SectionRenderDispatcher$RenderSection;getVisibility(JJ)F"))
    private float pingmod$rememberTerrain(float fade, @Local RenderSection section,
            @Local SectionMesh mesh, @Local ChunkSectionLayer layer) {
        if (pingmod$active && fade >= 1 && layer == ChunkSectionLayer.SOLID && mesh instanceof CompiledSectionMesh) {
            try {
                pingmod$culling.consider(section.getBoundingBox(), mesh);
            } catch (RuntimeException e) {
                pingmod$disableCulling(e);
            }
        }
        return fade;
    }

    @Unique
    private void pingmod$disableCulling(RuntimeException error) {
        pingmod$active = false;
        pingmod$failed = true;
        PingMod.LOGGER.warn("Camera block culling failed. Using normal terrain rendering.", error);
    }
}
