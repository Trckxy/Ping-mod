package com.example.pingmod.mixin;

import com.example.pingmod.client.CoveredBlockCheck;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.renderer.block.ModelBlockRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(ModelBlockRenderer.class)
abstract class LeafFaceMixin implements CoveredBlockCheck.LeafRenderer {
    @Shadow @Final private boolean cull;
    @Unique private CoveredBlockCheck pingmod$leafCheck;

    @Override
    public void pingmod$bindLeafCheck(CoveredBlockCheck check) {
        if (cull) pingmod$leafCheck = check;
    }

    // Both lighting paths begin with empty "known" and "visible" masks.
    // Pre-mark only proven hidden directions. Unculled quads remain untouched.
    @ModifyVariable(method = {"tesselateAmbientOcclusion", "tesselateFlat"},
            at = @At(value = "STORE", ordinal = 0), name = "cacheValid", require = 0)
    private int pingmod$knownLeafFaces(int original, @Local(argsOnly = true) BlockPos pos,
            @Local(argsOnly = true) BlockState state) {
        if (pingmod$leafCheck == null || original != 0 || !(state.getBlock() instanceof LeavesBlock)) return original;
        return pingmod$leafCheck.knownHiddenLeafFaces(pos, state);
    }
}
