package com.example.pingmod.mixin;

import com.example.pingmod.PingMod;
import com.example.pingmod.client.CameraBlockCulling;
import com.example.pingmod.client.VisibilityConfig;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import net.minecraft.client.renderer.chunk.SectionMesh;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher.RenderSection;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher.RenderSectionBufferSlice;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.util.Util;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(LevelRenderer.class)
abstract class CameraBlockCullingMixin {
    @Shadow @Final private LevelRenderState levelRenderState;
    @Shadow private SectionRenderDispatcher sectionRenderDispatcher;
    @Unique private static final ChunkSectionLayer[] PINGMOD_NO_LAYERS = new ChunkSectionLayer[0];
    @Unique private final CameraBlockCulling pingmod$culling = new CameraBlockCulling();
    @Unique private boolean pingmod$active;
    @Unique private boolean pingmod$skipEmptyLayers;
    @Unique private static final long PINGMOD_RETRY_MS = 1000L;
    @Unique private long pingmod$retryAt = Long.MIN_VALUE;
    @Unique private boolean pingmod$warned;

    // Vanilla has locked the dispatcher and captured both fade times here.
    @ModifyExpressionValue(method = "extractSectionDrawGroups", require = 0,
        at = @At(value = "FIELD", target = "Lnet/minecraft/client/renderer/LevelRenderer;visibleSections:Lit/unimi/dsi/fastutil/objects/ObjectArrayList;"))
    private ObjectArrayList<RenderSection> pingmod$beginTerrain(ObjectArrayList<RenderSection> sections,
            @Local(ordinal = 0) long fadeDuration, @Local(ordinal = 1) long now) {
        pingmod$active = false;
        if (!VisibilityConfig.isCameraBlockCullingEnabled()) {
            pingmod$retryAt = Long.MIN_VALUE;
            pingmod$warned = false;
            return sections;
        }
        // The clock may have a negative origin or reset between worlds.
        if (now < pingmod$retryAt && pingmod$retryAt - now <= PINGMOD_RETRY_MS) return sections;
        try {
            if (pingmod$culling.begin(levelRenderState.cameraRenderState)) {
                pingmod$culling.collect(sections, sectionRenderDispatcher, now, fadeDuration);
                pingmod$skipEmptyLayers = VisibilityConfig.areCompileOptimizationsEnabled();
                pingmod$active = true;
            }
        } catch (RuntimeException e) {
            pingmod$disableCulling(e);
        }
        return sections;
    }

    // Filter only this pass's terrain layers. Never remove sections from the
    // shared visible list, compilation queue or block entity extraction.
    @ModifyExpressionValue(method = "extractSectionDrawGroups", require = 0,
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/chunk/ChunkSectionLayer;values()[Lnet/minecraft/client/renderer/chunk/ChunkSectionLayer;"))
    private ChunkSectionLayer[] pingmod$selectTerrain(ChunkSectionLayer[] layers,
            @Local RenderSection section, @Local SectionMesh mesh) {
        if (!pingmod$active) return layers;
        if (mesh == CompiledSectionMesh.EMPTY || mesh == CompiledSectionMesh.UNCOMPILED) return PINGMOD_NO_LAYERS;
        if (!pingmod$culling.hasBarriers() || !CameraBlockCulling.isStandardMesh(mesh)) return layers;
        try {
            if (pingmod$culling.hidden(section.getBoundingBox())) {
                return PINGMOD_NO_LAYERS;
            }
        } catch (RuntimeException e) {
            pingmod$disableCulling(e);
        }
        return layers;
    }

    // After six-face compilation, use the current mesh's actual layer draw.
    // Vanilla discards a null draw after looking up the buffer. Skip that lookup
    // without caching layer flags or changing the order of any drawable layers.
    @WrapOperation(method = "extractSectionDrawGroups", require = 0,
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/chunk/SectionRenderDispatcher;getRenderSectionSlice(Lnet/minecraft/client/renderer/chunk/SectionMesh;Lnet/minecraft/client/renderer/chunk/ChunkSectionLayer;)Lnet/minecraft/client/renderer/chunk/SectionRenderDispatcher$RenderSectionBufferSlice;"))
    private RenderSectionBufferSlice pingmod$lookupLayer(SectionRenderDispatcher dispatcher,
            SectionMesh mesh, ChunkSectionLayer layer, Operation<RenderSectionBufferSlice> original,
            @Local SectionMesh.SectionDraw draw) {
        if (draw == null && pingmod$active && pingmod$skipEmptyLayers && CameraBlockCulling.isStandardMesh(mesh)) {
            return null;
        }
        return original.call(dispatcher, mesh, layer);
    }

    @Unique
    private void pingmod$disableCulling(RuntimeException error) {
        pingmod$active = false;
        pingmod$retryAt = Util.getMillis() + PINGMOD_RETRY_MS;
        if (!pingmod$warned) {
            pingmod$warned = true;
            PingMod.LOGGER.warn("Camera block culling failed. Using normal rendering and retrying in one second.", error);
        }
    }
}
