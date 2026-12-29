package com.example.pingmod.client;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import net.fabricmc.fabric.api.client.renderer.v1.Renderer;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.QuadEmitter;
import net.fabricmc.fabric.impl.client.indigo.renderer.IndigoRenderer;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;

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
                    var probe = new FaceProbe();
                    region.reads = 0;
                    var models = new BlockStateModelSet(Map.of(), new TestModel(probe));
                    var compiler = new SectionCompiler(smooth, true, models, null, null);
                    compiler.compile(SectionPos.of(0, 0, 0), region, null, null);
                    String context = "smooth=" + smooth + ", flags=" + mode;
                    assertEquals(8, probe.general, context);
                    // 4096 visits plus 48 neighbor checks. The combined path
                    // can reuse 12 earlier neighbors, four along each axis.
                    assertEquals(4096 + (mode == (six | leaves) ? 36 : 48), region.reads, context);
                    for (Direction dir : Direction.values()) {
                        int expected = (mode & leaves) != 0 ? 4 : 8;
                        assertEquals(expected, probe.counts[dir.ordinal()], context + ", face=" + dir);
                    }
                }
            }
        } finally {
            flags.setInt(null, saved);
            LeavesBlock.setCutoutLeaves(cutout);
        }
    }

    private static class TestRegion extends RenderSectionRegion {
        int reads;
        private TestRegion() { super(null, 0, 0, 0, null); }

        @Override public BlockState getBlockState(BlockPos p) {
            reads++;
            if (p.getX() > 1 || p.getY() > 1 || p.getZ() > 1
                    || p.getX() < 0 || p.getY() < 0 || p.getZ() < 0) return Blocks.AIR.defaultBlockState();
            return (p.getX() == 0 ? Blocks.OAK_LEAVES : Blocks.BIRCH_LEAVES).defaultBlockState();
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
