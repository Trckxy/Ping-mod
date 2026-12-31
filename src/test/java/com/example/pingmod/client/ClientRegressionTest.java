package com.example.pingmod.client;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.world.entity.monster.Guardian;
import net.minecraft.world.entity.monster.Shulker;
import net.minecraft.world.entity.monster.illager.Illusioner;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objenesis.ObjenesisStd;

import static org.junit.jupiter.api.Assertions.*;

class ClientRegressionTest {
    // Load each transformed target under Fabric without starting a game window.
    // This catches invalid mixin signatures even for settings that start disabled.
    @Test
    void quickChangesOnlyPersistTheFinalSettings(@TempDir Path dir) throws ReflectiveOperationException, IOException {
        var memoryPath = MemoryConfig.class.getDeclaredField("configPath");
        var particlePath = ParticleCullingConfig.class.getDeclaredField("configPath");
        memoryPath.setAccessible(true);
        particlePath.setAccessible(true);
        // The headless launcher does not initialize the user's configuration.
        assertNull(memoryPath.get(null));
        assertNull(particlePath.get(null));
        Path memory = dir.resolve("memory.properties");
        Path particles = dir.resolve("particles.properties");
        boolean adaptive = MemoryConfig.isAdaptiveRenderDistanceEnabled();
        boolean enabled = ParticleCullingConfig.isEnabled();
        int distance = ParticleCullingConfig.getDistanceChunks();
        int changed = distance == 8 ? 7 : 8;
        try {
            memoryPath.set(null, memory);
            particlePath.set(null, particles);
            MemoryConfig.setAdaptiveRenderDistanceEnabled(!adaptive);
            ParticleCullingConfig.setEnabled(!enabled);
            ParticleCullingConfig.setDistanceChunks(changed);
            MemoryConfig.setAdaptiveRenderDistanceEnabled(adaptive);
            ParticleCullingConfig.setEnabled(enabled);
            ParticleCullingConfig.setDistanceChunks(distance);
            MemoryConfig.flushPendingSave(true);
            ParticleCullingConfig.flushPendingSave(true);
            assertFalse(Files.exists(memory));
            assertFalse(Files.exists(particles));

            MemoryConfig.setAdaptiveRenderDistanceEnabled(!adaptive);
            ParticleCullingConfig.setDistanceChunks(changed);
            ParticleCullingConfig.setEnabled(!enabled);
            assertFalse(Files.exists(memory));
            assertFalse(Files.exists(particles));
            MemoryConfig.flushPendingSave(true);
            ParticleCullingConfig.flushPendingSave(true);
            assertTrue(Files.readString(memory).contains("adaptive-render-distance=" + !adaptive));
            String result = Files.readString(particles);
            assertTrue(result.contains("cull-distant-particles=" + !enabled));
            assertTrue(result.contains("particle-distance-chunks=" + changed));
        } finally {
            MemoryConfig.setAdaptiveRenderDistanceEnabled(adaptive);
            ParticleCullingConfig.setEnabled(enabled);
            ParticleCullingConfig.setDistanceChunks(distance);
            MemoryConfig.flushPendingSave(true);
            ParticleCullingConfig.flushPendingSave(true);
            memoryPath.set(null, null);
            particlePath.set(null, null);
        }
    }

    @Test
    void blockedConfigCanLoadBackupButCannotStartSave(@TempDir Path dir) throws IOException {
        Path primary = Files.createDirectory(dir.resolve("pingmod.properties"));
        Path backup = dir.resolve("pingmod.properties.bak");
        String good = "mob-occlusion=true\nextra=keep\n";
        Files.writeString(backup, good);
        assertEquals("true", ConfigFiles.loadVisibility(primary).getProperty("mob-occlusion"));
        assertThrows(IOException.class, () -> ConfigFiles.readVisibility(primary, true));
        assertEquals(good, Files.readString(backup));
        Files.delete(primary);
        assertEquals("keep", ConfigFiles.readVisibility(primary, true).getProperty("extra"));
    }

    @Test
    void mobBodyCannotHideEffectsOutsideItsBounds() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        var factory = new ObjenesisStd();
        var guardian = factory.newInstance(TestGuardian.class);
        var shulker = factory.newInstance(TestShulker.class);
        var illusioner = factory.newInstance(TestIllusioner.class);
        for (boolean active : new boolean[]{false, true, false}) {
            guardian.attacking = active;
            shulker.offset = active ? new Vec3(4, 0, 0) : null;
            illusioner.copies = active;
            assertEquals(active, MobOcclusionCheck.hasExtendedVisuals(guardian));
            assertEquals(active, MobOcclusionCheck.hasExtendedVisuals(shulker));
            assertEquals(active, MobOcclusionCheck.hasExtendedVisuals(illusioner));
        }
    }

    // Objenesis bypasses entity construction, so the test needs no running world.
    private static class TestGuardian extends Guardian {
        boolean attacking;
        TestGuardian() { super(null, null); }
        @Override public boolean hasActiveAttackTarget() { return attacking; }
    }

    private static class TestShulker extends Shulker {
        Vec3 offset;
        TestShulker() { super(null, null); }
        @Override public Vec3 getRenderPosition(float partialTick) { return offset; }
    }

    private static class TestIllusioner extends Illusioner {
        boolean copies;
        TestIllusioner() { super(null, null); }
        @Override public boolean isInvisible() { return copies; }
    }

    @Test
    void mobFailureRetriesOnlyOnExplicitReenable() {
        boolean saved = VisibilityConfig.isMobOcclusionEnabled();
        try {
            VisibilityConfig.setMobOcclusionEnabled(true);
            assertTrue(MobOcclusionCheck.disableAfterFailure());
            MobOcclusionCheck.clearCache();
            VisibilityConfig.setMobOcclusionEnabled(true);
            assertFalse(MobOcclusionCheck.disableAfterFailure());
            VisibilityConfig.setMobOcclusionEnabled(false);
            VisibilityConfig.setMobOcclusionEnabled(true);
            assertTrue(MobOcclusionCheck.disableAfterFailure());
        } finally {
            MobOcclusionCheck.onReenabled();
            VisibilityConfig.setMobOcclusionEnabled(saved);
        }
    }

    @Test
    void clientTargetsLoadWithCarbonHandlers() throws ReflectiveOperationException {
        checkTarget("renderer.LevelRenderer", "beginTerrain", "selectTerrain");
        checkTarget("renderer.chunk.SectionRenderDispatcher$RenderSection", "uploadLayers");
        checkTarget("renderer.extract.LevelExtractor", "hideOccludedMobs");
        checkTarget("renderer.blockentity.BlockEntityRenderDispatcher", "hideCoveredBlockEntities");
        checkTarget("particle.QuadParticleGroup", "drawParticle");
        checkTarget("Options$3", "savePreferredDistance");
        checkTarget("gui.screens.options.VideoSettingsScreen", "addPerformanceOptions");
        checkTarget("gui.screens.options.OptionsSubScreen", "getList");
    }

    private static void checkTarget(String name, String... handlers) throws ReflectiveOperationException {
        var target = Class.forName("net.minecraft.client." + name, false, ClientRegressionTest.class.getClassLoader());
        var methods = target.getDeclaredMethods();
        for (String handler : handlers) {
            assertTrue(Arrays.stream(methods).anyMatch(m -> m.getName().contains("pingmod$" + handler)),
                    name + " missing " + handler);
        }
    }

    @Test
    void recoverOnlyBrokenSettingsAndKeepBothVersions(@TempDir Path dir) throws IOException {
        Path config = dir.resolve("pingmod.properties");
        Path backup = dir.resolve("pingmod.properties.bak");
        String good = "six-face-block-check=true\nsection-render-cache=false\nleaf-culling=false\n";
        Files.writeString(backup, good);
        Files.writeString(config, "six-face-block-check=oops\nsection-render-cache=true\nleaf-culling=true\nextra=value\n");
        var settings = ConfigFiles.readVisibility(config, true);
        assertEquals("true", settings.getProperty("six-face-block-check"));
        assertEquals("true", settings.getProperty("section-render-cache"));
        assertEquals("true", settings.getProperty("leaf-culling"));
        assertEquals("value", settings.getProperty("extra"));
        assertEquals(good, Files.readString(backup));
        ConfigFiles.save(config, settings, "repaired");
        assertEquals(settings, ConfigFiles.readVisibility(config, false));
        Files.writeString(config, "oops=\\uXXZZ");
        assertEquals("false", ConfigFiles.readVisibility(config, true).getProperty("section-render-cache"));
        assertEquals(good, Files.readString(backup));
    }

    @Test
    void unrelatedCorruptionDoesNotEnableOldCombinedToggle(@TempDir Path dir) throws IOException {
        Path config = dir.resolve("pingmod.properties");
        Files.writeString(dir.resolve("pingmod.properties.bak"), "hide-covered-blocks=true\n");
        Files.writeString(config, "leaf-culling=false\nmob-occlusion=invalid\n");
        var settings = ConfigFiles.readVisibility(config, false);
        assertFalse(settings.containsKey("hide-covered-blocks"));
        assertFalse(settings.containsKey("six-face-block-check"));
        assertFalse(settings.containsKey("block-entity-culling"));
    }

    @Test
    void blockEntityShortcutsNeverCrossChunkEdges() {
        for (int origin : new int[]{-29_999_984, -16, 0, 29_999_968}) {
            for (int x = 0; x < 16; x++) {
                for (int z = 0; z < 16; z++) {
                    var pos = new BlockPos(origin + x, 15, origin + z);
                    var chunk = SectionPos.of(pos);
                    boolean sameColumn = true;
                    for (Direction face : Direction.values()) {
                        var neighbor = SectionPos.of(pos.relative(face));
                        if (neighbor.x() != chunk.x() || neighbor.z() != chunk.z()) sameColumn = false;
                    }
                    assertEquals(sameColumn, BlockEntityOcclusionCheck.neighborsShareChunk(pos));
                }
            }
        }
    }

    @Test
    void refreshChecksElapsedTimeWithinTallColumns() {
        long expired = System.nanoTime() - 1_000_000L;
        for (int inspected = 1; inspected <= 128; inspected++) {
            assertEquals(inspected % 4 == 0, SectionRefresh.scanBudgetSpent(inspected, expired));
        }
    }

    @Test
    void refreshMatchesMinecraftNearbyDistance() {
        for (var camera : new BlockPos[]{BlockPos.ZERO, new BlockPos(-8, 8, 24),
                new BlockPos(29_999_921, -51, -29_999_949)}) {
            var origin = SectionPos.of(camera);
            for (int x = origin.x() - 3; x <= origin.x() + 3; x++)
                for (int z = origin.z() - 3; z <= origin.z() + 3; z++) {
                    double limit = SectionRefresh.nearbyHeightLimitSquared(camera, x, z);
                    for (int y = origin.y() - 3; y <= origin.y() + 3; y++) {
                        double distance = SectionPos.of(x, y, z).center().distSqr(camera);
                        assertEquals(distance < 768.0, SectionRefresh.isNearby(camera.getY(), y, limit));
                    }
                }
        }
        double limit = SectionRefresh.nearbyHeightLimitSquared(new BlockPos(-8, -8, -8), 0, 0);
        assertFalse(SectionRefresh.isNearby(-8, 0, limit));
    }

    @Test
    void fractionalScrollLeavesBothEndsOfSettingsList() throws ReflectiveOperationException {
        var menu = new ObjenesisStd().newInstance(CoveredBlocksScreen.class);
        set(menu, "descX", 140);
        set(menu, "doneY", 240);
        set(menu, "row", 20);
        set(menu, "maxScroll", 100);
        var offset = CoveredBlocksScreen.class.getDeclaredField("scrollOffset");
        offset.setAccessible(true);
        for (int start : new int[]{0, 100}) {
            offset.setInt(menu, start);
            double delta = start == 0 ? -0.00625 : 0.00625;
            for (int i = 0; i < 8; i++) assertTrue(menu.mouseScrolled(60, 60, 0, delta));
            assertEquals(start == 0 ? 2 : 98, offset.getInt(menu));
        }
    }

    private static void set(CoveredBlocksScreen menu, String name, int value) throws ReflectiveOperationException {
        var field = CoveredBlocksScreen.class.getDeclaredField(name);
        field.setAccessible(true);
        field.setInt(menu, value);
    }
}
