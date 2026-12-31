package com.example.pingmod.client;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import net.fabricmc.fabric.api.client.renderer.v1.Renderer;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.QuadEmitter;
import net.fabricmc.fabric.impl.client.indigo.renderer.IndigoRenderer;
import net.minecraft.SharedConstants;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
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
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.objenesis.ObjenesisStd;

import static org.junit.jupiter.api.Assertions.*;

class LeafCullingTest {
    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        // The JUnit launcher skips client entrypoints, including Indigo's.
        Renderer.register(IndigoRenderer.INSTANCE);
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
    void disablingAfterModelLookupRestoresFabricFaceChecks() throws ReflectiveOperationException {
        Field flags = field(VisibilityConfig.class, "appliedFlags");
        int saved = flags.getInt(null);
        int leaves = field(VisibilityConfig.class, "LEAVES").getInt(null);
        int six = field(VisibilityConfig.class, "SIX_FACE").getInt(null);
        var probe = new FaceProbe();
        var model = new TestModel(probe);
        var state = Blocks.OAK_LEAVES.defaultBlockState();
        var section = SectionPos.of(0, 0, 0);
        var west = section.origin();
        var current = west.east();
        try {
            flags.setInt(null, six | leaves);
            var check = CoveredBlockCheck.acquire(section);
            try {
                assertFalse(check.isCovered(null, west, state));
                assertSame(model, check.filterLeafModel(model, west, state));
                assertFalse(check.isCovered(null, current, state));
                var filtered = check.filterLeafModel(model, current, state);
                assertNotSame(model, filtered);

                // The client switched off culling while the worker held a prepared model.
                flags.setInt(null, six);
                filtered.emitQuads(null, null, current, state, null, face -> face == Direction.EAST);
                assertEquals(1, probe.counts[Direction.WEST.ordinal()]);
                assertEquals(0, probe.counts[Direction.EAST.ordinal()]);
                assertEquals(1, probe.general);
            } finally {
                check.release();
            }
        } finally {
            flags.setInt(null, saved);
        }
    }

    @Test
    void compilerUsesOnlyKnownFacesWithFlatAndSmoothLighting() throws ReflectiveOperationException {
        Field flags = field(VisibilityConfig.class, "appliedFlags");
        int saved = flags.getInt(null);
        int leaves = field(VisibilityConfig.class, "LEAVES").getInt(null);
        int six = field(VisibilityConfig.class, "SIX_FACE").getInt(null);
        // Only a state lookup is needed. Avoid constructing a ClientLevel and light engine.
        var region = new ObjenesisStd().newInstance(TestRegion.class);
        boolean cutout = field(LeavesBlock.class, "cutoutLeaves").getBoolean(null);
        try {
            LeavesBlock.setCutoutLeaves(true);
            for (boolean smooth : new boolean[]{false, true}) {
                for (int mode : new int[]{0, six, leaves, six | leaves, 0}) {
                    flags.setInt(null, mode);
                    boolean combined = mode == (six | leaves);
                    int exposed = (mode & leaves) != 0 ? 4 : 8;
                    // A 2x2x2 cube shares four faces on each axis.
                    verifyMesh(region, Shape.CUBE, smooth, 8, combined ? 36 : 48, exposed);
                }

                // Reuse the same worker. A solid canopy followed by isolated
                // leaves would reveal stale face bits from the previous section.
                flags.setInt(null, leaves);
                verifyMesh(region, Shape.FULL, smooth, 4096, 24576, 256);
                flags.setInt(null, leaves | six);
                verifyMesh(region, Shape.FULL, smooth, 4096, 13056, 256);
                // A canopy crossing every section edge still uses the normal
                // neighbor test at the border. The general quads must survive.
                verifyMesh(region, Shape.SURROUNDED, smooth, 4096, 13056, 0);
                verifyMesh(region, Shape.CHECKERBOARD, smooth, 2048, 12288, 2048);
                verifyMesh(region, Shape.CUBE, smooth, 8, 36, 4);
                // Stone is visible through leaves. A leaf marker must never
                // count as solid when testing the next stone block.
                // Six faces against earlier stone can skip the neighbor lookup.
                verifyMesh(region, Shape.STONE_AND_LEAVES, smooth, 8, 42, 6);
                // 3 axes x 15 inner planes x 128 leaf-to-stone pairs.
                verifyMesh(region, Shape.MIXED_SECTION, smooth, 4096, 24576 - 5760, 2176);
                // Reuse the same scratch buffer after stone. Glass must stay open.
                verifyMesh(region, Shape.GLASS_AND_LEAVES, smooth, 8, 48, 8);
            }
        } finally {
            flags.setInt(null, saved);
            LeavesBlock.setCutoutLeaves(cutout);
        }
    }

    private static void verifyMesh(TestRegion region, Shape shape, boolean smooth, int blocks,
                                   int neighbors, int exposedPerSide) {
        region.reads = 0;
        region.shape = shape;
        var probe = new FaceProbe();
        var models = new BlockStateModelSet(Map.of(), new TestModel(probe));
        var compiler = new SectionCompiler(smooth, true, models, null, null);
        compiler.compile(TestRegion.ORIGIN, region, null, null);
        String context = shape + ", smooth=" + smooth + ", leaves=" + VisibilityConfig.shouldCullLeaves()
                + ", six=" + VisibilityConfig.areCompileOptimizationsEnabled();
        assertEquals(blocks, probe.general, context);
        assertEquals(4096 + neighbors, region.reads, context);
        for (Direction dir : Direction.values()) {
            assertEquals(exposedPerSide, probe.counts[dir.ordinal()], context + ", face=" + dir);
        }
    }

    private enum Shape { CUBE, FULL, SURROUNDED, CHECKERBOARD, STONE_AND_LEAVES, MIXED_SECTION, GLASS_AND_LEAVES }

    private static class TestRegion extends RenderSectionRegion {
        static final SectionPos ORIGIN = SectionPos.of(-32, -3, 15);
        Shape shape;
        int reads;
        private TestRegion() { super(null, 0, 0, 0, null); }

        @Override public BlockState getBlockState(BlockPos p) {
            reads++;
            int x = p.getX() - ORIGIN.minBlockX();
            int y = p.getY() - ORIGIN.minBlockY();
            int z = p.getZ() - ORIGIN.minBlockZ();
            if (shape == Shape.SURROUNDED) return Blocks.OAK_LEAVES.defaultBlockState();
            int size = switch (shape) {
                case CUBE, STONE_AND_LEAVES, GLASS_AND_LEAVES -> 2;
                default -> 16;
            };
            if (x < 0 || y < 0 || z < 0 || x >= size || y >= size || z >= size
                    || (shape == Shape.CHECKERBOARD && (x + y + z) % 2 != 0)) {
                return Blocks.AIR.defaultBlockState();
            }
            if ((x + y + z) % 2 != 0) {
                if (shape == Shape.GLASS_AND_LEAVES) return Blocks.GLASS.defaultBlockState();
                if (shape == Shape.STONE_AND_LEAVES || shape == Shape.MIXED_SECTION) return Blocks.STONE.defaultBlockState();
            }
            return ((x & 1) == 0 ? Blocks.OAK_LEAVES : Blocks.BIRCH_LEAVES).defaultBlockState();
        }
    }

    // Avoid SingleVariant's global Minecraft.options read in a headless test.
    private static class TestModel extends SingleVariant {
        private final FaceProbe probe;
        TestModel(FaceProbe probe) { super(probe); this.probe = probe; }

        @Override public void emitQuads(QuadEmitter emitter, BlockAndTintGetter level, BlockPos pos,
                BlockState state, RandomSource random, Predicate<Direction> cullTest) {
            probe.emitQuads(emitter, cullTest);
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
