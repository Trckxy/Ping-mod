package com.example.pingmod.client;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;

import net.minecraft.SharedConstants;
import net.minecraft.client.renderer.block.BlockStateModelSet;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.block.dispatch.SingleVariant;
import net.minecraft.client.renderer.chunk.RenderSectionRegion;
import net.minecraft.client.renderer.chunk.SectionCompiler;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.client.resources.model.sprite.Material;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class LeafCullingTest {
    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    // Set the worker snapshot directly so tests never touch player settings or saves.
    private static Field field(Class<?> owner, String name) throws ReflectiveOperationException {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    @Test
    void cutoutLeavesRespectToggleAndExposedFaces() throws ReflectiveOperationException {
        Field flags = field(VisibilityConfig.class, "appliedFlags");
        int saved = flags.getInt(null);
        boolean cutout = field(LeavesBlock.class, "cutoutLeaves").getBoolean(null);
        var oak = Blocks.OAK_LEAVES.defaultBlockState();
        var birch = Blocks.BIRCH_LEAVES.defaultBlockState();
        try {
            LeavesBlock.setCutoutLeaves(true);
            flags.setInt(null, 0);
            assertTrue(Block.shouldRenderFace(oak, birch, Direction.WEST));
            flags.setInt(null, field(VisibilityConfig.class, "LEAVES").getInt(null));
            assertFalse(Block.shouldRenderFace(oak, birch, Direction.WEST));
            assertTrue(Block.shouldRenderFace(oak, Blocks.AIR.defaultBlockState(), Direction.WEST));
            flags.setInt(null, 0);
            LeavesBlock.setCutoutLeaves(false);
            assertFalse(Block.shouldRenderFace(oak, birch, Direction.WEST));
        } finally {
            flags.setInt(null, saved);
            LeavesBlock.setCutoutLeaves(cutout);
        }
    }

    @Test
    void compilerUsesOnlyKnownFacesWithFlatAndSmoothLighting() throws ReflectiveOperationException {
        Field flags = field(VisibilityConfig.class, "appliedFlags");
        int saved = flags.getInt(null);
        int leaves = field(VisibilityConfig.class, "LEAVES").getInt(null);
        int six = field(VisibilityConfig.class, "SIX_FACE").getInt(null);
        var region = mock(RenderSectionRegion.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        when(region.getBlockState(any(BlockPos.class))).thenAnswer(call -> {
            BlockPos p = call.getArgument(0);
            if ((p.getX() | p.getY() | p.getZ()) >>> 1 != 0) return Blocks.AIR.defaultBlockState();
            return (p.getX() == 0 ? Blocks.OAK_LEAVES : Blocks.BIRCH_LEAVES).defaultBlockState();
        });
        try {
            for (boolean smooth : new boolean[]{false, true}) {
                for (int mode : new int[]{0, six, leaves, six | leaves, 0}) {
                    flags.setInt(null, mode);
                    var probe = new FaceProbe();
                    var models = new BlockStateModelSet(Map.of(), new SingleVariant(probe));
                    var compiler = new SectionCompiler(smooth, true, models, null, null);
                    compiler.compile(SectionPos.of(0, 0, 0), region, null, null);
                    String context = "smooth=" + smooth + ", flags=" + mode;
                    assertEquals(8, probe.general, context);
                    for (Direction dir : Direction.values()) {
                        // A 2x2x2 cube has four shared faces along each axis.
                        boolean earlier = dir == Direction.WEST || dir == Direction.DOWN || dir == Direction.NORTH;
                        int expected = mode == (six | leaves) && earlier ? 4 : 8;
                        assertEquals(expected, probe.counts[dir.ordinal()], context + ", face=" + dir);
                    }
                }
            }
        } finally {
            flags.setInt(null, saved);
        }
    }

    // Asking for quads is observable even with no vertices, GPU or texture atlas.
    private static final class FaceProbe implements BlockStateModelPart {
        final int[] counts = new int[Direction.values().length];
        int general;

        @Override public List<BakedQuad> getQuads(Direction direction) {
            if (direction == null) general++;
            else counts[direction.ordinal()]++;
            return List.of();
        }

        @Override public boolean useAmbientOcclusion() { return true; }
        @Override public int materialFlags() { return 0; }
        @Override public Material.Baked particleMaterial() { return null; }
    }
}
