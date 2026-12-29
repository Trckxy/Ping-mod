package com.example.pingmod.client;

import java.util.List;
import java.util.function.Predicate;

import net.fabricmc.fabric.api.client.renderer.v1.mesh.QuadEmitter;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.resources.model.sprite.Material;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;

/** Scratch model used only for the synchronous section draw immediately after lookup. */
final class LeafModel implements BlockStateModel, Predicate<Direction> {
    private BlockStateModel source;
    private Predicate<Direction> fallback;
    private int hidden;

    LeafModel prepare(BlockStateModel source, int hidden) {
        this.source = source;
        this.hidden = hidden;
        return this;
    }

    void clear() {
        source = null;
        fallback = null;
    }

    @Override
    public void emitQuads(QuadEmitter emitter, BlockAndTintGetter level, BlockPos pos, BlockState state,
                         RandomSource random, Predicate<Direction> cullTest) {
        fallback = cullTest;
        try {
            source.emitQuads(emitter, level, pos, state, random, this);
        } finally {
            fallback = null;
        }
    }

    @Override
    public boolean test(Direction face) {
        // Settings can change after model lookup, even between face requests.
        if (face != null && (hidden & (1 << face.ordinal())) != 0 && VisibilityConfig.shouldCullLeaves()) {
            return true;
        }
        return fallback.test(face);
    }

    @Override public void collectParts(RandomSource random, List<BlockStateModelPart> parts) {
        source.collectParts(random, parts);
    }

    @Override public Material.Baked particleMaterial() { return source.particleMaterial(); }
    @Override public int materialFlags() { return source.materialFlags(); }
    @Override public Object createGeometryKey(BlockAndTintGetter level, BlockPos pos, BlockState state, RandomSource random) {
        return source.createGeometryKey(level, pos, state, random);
    }
}
