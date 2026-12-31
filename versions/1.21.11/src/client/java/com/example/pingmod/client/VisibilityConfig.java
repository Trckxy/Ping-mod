package com.example.pingmod.client;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Properties;

import com.example.pingmod.PingMod;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.chunk.RenderSectionRegion;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;

public final class VisibilityConfig {
    private static final String ENABLED_KEY = "hide-covered-blocks";
    private static final String SECTION_CACHE_KEY = "section-render-cache";
    private static final String SIX_FACE_KEY = "six-face-block-check";
    private static final String BLOCK_ENTITY_KEY = "block-entity-culling";
    private static final String MOB_KEY = "mob-occlusion";
    private static final ThreadLocal<BlockPos.MutableBlockPos> NEIGHBOR_POS =
        ThreadLocal.withInitial(BlockPos.MutableBlockPos::new);
    private static final ThreadLocal<CompileCache> COMPILE_CACHE = new ThreadLocal<>();

    private static volatile boolean sectionRenderCacheEnabled = true;
    private static volatile boolean sixFaceBlockCheckEnabled = true;
    private static volatile boolean blockEntityCullingEnabled = true;
    private static volatile boolean mobOcclusionEnabled = true;
    private static volatile boolean playerPresent;
    private static volatile boolean spectator;
    private static volatile boolean compileOptimizationsEnabled = true;
    private static Path configPath;
    private static Properties pendingChanges;
    private static long retryDeadline;

    private VisibilityConfig() {
    }

    public static void load(Minecraft client) {
        pendingChanges = null;
        configPath = client.gameDirectory.toPath().resolve("config").resolve("pingmod.properties");
        Properties properties = ConfigFiles.loadVisibility(configPath);
        String legacy = properties.getProperty(ENABLED_KEY, "false");
        sectionRenderCacheEnabled = Boolean.parseBoolean(properties.getProperty(SECTION_CACHE_KEY, legacy));
        sixFaceBlockCheckEnabled = Boolean.parseBoolean(properties.getProperty(SIX_FACE_KEY, legacy));
        blockEntityCullingEnabled = Boolean.parseBoolean(properties.getProperty(BLOCK_ENTITY_KEY, legacy));
        mobOcclusionEnabled = Boolean.parseBoolean(properties.getProperty(MOB_KEY, legacy));
        updateCompileOptimizationFlag();
    }

    private static void updateCompileOptimizationFlag() {
        compileOptimizationsEnabled = sectionRenderCacheEnabled || sixFaceBlockCheckEnabled;
    }

    public static boolean areCompileOptimizationsEnabled() { return compileOptimizationsEnabled; }
    public static boolean isEnabled() { return sixFaceBlockCheckEnabled; }
    public static boolean isSectionRenderCacheEnabled() { return sectionRenderCacheEnabled; }
    public static boolean isSixFaceBlockCheckEnabled() { return sixFaceBlockCheckEnabled; }
    public static boolean isBlockEntityCullingEnabled() { return blockEntityCullingEnabled; }
    public static boolean isMobOcclusionEnabled() { return mobOcclusionEnabled; }

    public static boolean shouldFilterCoveredBlocks() {
        return sixFaceBlockCheckEnabled;
    }

    public static boolean shouldFilterCoveredMobs() {
        return mobOcclusionEnabled && playerPresent && !spectator;
    }

    public static void updateRenderContext(boolean hasPlayer, boolean isSpectator) {
        playerPresent = hasPlayer;
        spectator = isSpectator;
        if (pendingChanges != null && System.nanoTime() - retryDeadline >= 0) savePendingChanges();
    }

    public static void setEnabled(boolean value) {
        if (sixFaceBlockCheckEnabled == value) return;
        sixFaceBlockCheckEnabled = value;
        updateCompileOptimizationFlag();
        Minecraft client = Minecraft.getInstance();
        if (client.level != null && client.levelRenderer != null) {
            try {
                client.levelRenderer.allChanged();
            } catch (RuntimeException | IncompatibleClassChangeError failure) {
                PingMod.LOGGER.warn("Terrain refresh failed. New settings will apply as sections rebuild.", failure);
            }
        }
        save(SIX_FACE_KEY, value);
    }

    public static void setSectionRenderCacheEnabled(boolean value) { if (sectionRenderCacheEnabled != value) { sectionRenderCacheEnabled = value; updateCompileOptimizationFlag(); save(SECTION_CACHE_KEY, value); } }
    public static void setSixFaceBlockCheckEnabled(boolean value) { setEnabled(value); }
    public static void setBlockEntityCullingEnabled(boolean value) { if (blockEntityCullingEnabled != value) { blockEntityCullingEnabled = value; save(BLOCK_ENTITY_KEY, value); } }
    public static void setMobOcclusionEnabled(boolean value) {
        if (mobOcclusionEnabled == value) return;
        if (value) MobOcclusionCheck.onReenabled();
        mobOcclusionEnabled = value;
        save(MOB_KEY, value);
    }

    public static void beginCompile(RenderSectionRegion region, SectionPos sectionPos,
                                    boolean sectionCacheEnabled, boolean sixFaceEnabled) {
        CompileCache cache = COMPILE_CACHE.get();
        if (cache != null && (cache.active || cache.parent != null)) {
            // A renderer can compile another section on the same worker.
            // Even a disabled inner call must not see the outer position.
            CompileCache nested = new CompileCache();
            nested.parent = cache;
            cache = nested;
            COMPILE_CACHE.set(cache);
        } else if (!sectionCacheEnabled && !sixFaceEnabled) {
            return;
        } else if (cache == null) {
            cache = new CompileCache();
            COMPILE_CACHE.set(cache);
        }
        cache.begin(region, sectionPos, sectionCacheEnabled, sixFaceEnabled);
    }

    // Leave the parent on the stack until the compiler's finally block.
    public static void skipCurrentCompileChecks() {
        CompileCache cache = COMPILE_CACHE.get();
        if (cache == null) return;
        cache.stateCacheEnabled = false;
        cache.sixFaceEnabled = false;
        cache.hasCurrentPos = false;
    }

    public static void endCompile() {
        CompileCache cache = COMPILE_CACHE.get();
        if (cache == null) return;
        cache.end();
        if (cache.parent != null) {
            COMPILE_CACHE.set(cache.parent);
            cache.parent = null;
        }
    }

    public static BlockState getCompileBlockState(RenderSectionRegion region, BlockPos pos) {
        CompileCache cache = COMPILE_CACHE.get();
        if (cache == null || cache.region != region) {
            return region.getBlockState(pos);
        }
        if (cache.sixFaceEnabled) {
            cache.currentPos.set(pos.getX(), pos.getY(), pos.getZ());
            cache.hasCurrentPos = true;
            cache.visibilityCheckDone = false;
        }
        if (cache.stateCacheEnabled) {
            int index = cache.indexOrMinusOne(pos);
            if (index >= 0) {
                return cache.stateAt(pos, index);
            }
        }

        return region.getBlockState(pos);
    }

    public static boolean isCurrentBlockCovered() {
        return isCurrentBlockCovered(null);
    }

    public static boolean isCurrentBlockCovered(BlockState state) {
        CompileCache cache = COMPILE_CACHE.get();
        return cache != null && cache.active && cache.sixFaceEnabled && cache.hasCurrentPos
            && cache.region != null && (state == null || state.isSolidRender())
            && isFullyOccluded(cache.region, cache.currentPos);
    }

    public static boolean isFullyOccluded(BlockAndTintGetter level, BlockPos pos) {
        CompileCache cache = COMPILE_CACHE.get();
        boolean isCurrentCompileBlock = cache != null && cache.active
            && cache.region == level
            && cache.hasCurrentPos
            && cache.currentPos.equals(pos);
        if (isCurrentCompileBlock && cache.visibilityCheckDone) {
            return cache.currentBlockFullyOccluded;
        }

        boolean fullyOccluded = checkFullyOccluded(level, pos, cache);
        if (isCurrentCompileBlock) {
            cache.currentBlockFullyOccluded = fullyOccluded;
            cache.visibilityCheckDone = true;
        }
        return fullyOccluded;
    }

    private static boolean checkFullyOccluded(BlockAndTintGetter level, BlockPos pos, CompileCache cache) {
        BlockPos.MutableBlockPos neighbor = NEIGHBOR_POS.get();

        neighbor.setWithOffset(pos, 0, 1, 0);
        if (!isNeighborSolidRender(level, neighbor, cache)) {
            return false;
        }

        neighbor.setWithOffset(pos, 1, 0, 0);
        if (!isNeighborSolidRender(level, neighbor, cache)) {
            return false;
        }
        neighbor.setWithOffset(pos, -1, 0, 0);
        if (!isNeighborSolidRender(level, neighbor, cache)) {
            return false;
        }
        neighbor.setWithOffset(pos, 0, 0, 1);
        if (!isNeighborSolidRender(level, neighbor, cache)) {
            return false;
        }
        neighbor.setWithOffset(pos, 0, 0, -1);
        if (!isNeighborSolidRender(level, neighbor, cache)) {
            return false;
        }
        neighbor.setWithOffset(pos, 0, -1, 0);
        return isNeighborSolidRender(level, neighbor, cache);
    }

    private static boolean isNeighborSolidRender(BlockAndTintGetter level, BlockPos pos, CompileCache cache) {
        if (cache != null && cache.active && cache.stateCacheEnabled && cache.region == level) {
            int index = cache.indexOrMinusOne(pos);
            if (index >= 0) {
                byte flag = cache.flags[index];
                if (flag == CompileCache.SOLID) return true;
                if (flag == CompileCache.OPEN) return false;
                boolean solid = cache.stateAt(pos, index).isSolidRender();
                cache.flags[index] = solid ? CompileCache.SOLID : CompileCache.OPEN;
                return solid;
            }
        }
        return level.getBlockState(pos).isSolidRender();
    }

    private static void save(String key, boolean value) {
        if (configPath == null) return;
        if (pendingChanges == null) pendingChanges = new Properties();
        pendingChanges.setProperty(key, Boolean.toString(value));
        savePendingChanges();
    }

    private static void savePendingChanges() {
        try {
            Properties properties = ConfigFiles.readVisibility(configPath, true);
            properties.remove(ENABLED_KEY);
            properties.putIfAbsent(SECTION_CACHE_KEY, Boolean.toString(sectionRenderCacheEnabled));
            properties.putIfAbsent(SIX_FACE_KEY, Boolean.toString(sixFaceBlockCheckEnabled));
            properties.putIfAbsent(BLOCK_ENTITY_KEY, Boolean.toString(blockEntityCullingEnabled));
            properties.putIfAbsent(MOB_KEY, Boolean.toString(mobOcclusionEnabled));
            properties.putAll(pendingChanges);
            ConfigFiles.save(configPath, properties, "Ping Mod client settings");
            pendingChanges = null;
        } catch (IOException exception) {
            retryDeadline = System.nanoTime() + 5_000_000_000L;
            PingMod.LOGGER.warn("Could not save Carbon settings. Retrying in five seconds.", exception);
        }
    }

    private static final class CompileCache {
        // One byte tells us both whether a state was fetched this compile
        // and whether its solidity has already been tested.
        private static final byte UNKNOWN = 0;
        private static final byte FETCHED = 1;
        private static final byte SOLID = 2;
        private static final byte OPEN = 3;
        private BlockState[] states;
        private byte[] flags;
        private CompileCache parent;
        private RenderSectionRegion region;
        private int minX;
        private int minY;
        private int minZ;
        private boolean active;
        private boolean stateCacheEnabled;
        private boolean sixFaceEnabled;
        private final BlockPos.MutableBlockPos currentPos = new BlockPos.MutableBlockPos();
        private boolean hasCurrentPos;
        private boolean visibilityCheckDone;
        private boolean currentBlockFullyOccluded;

        private void begin(RenderSectionRegion region, SectionPos sectionPos,
                           boolean stateCacheEnabled, boolean sixFaceEnabled) {
            this.region = region;
            this.active = stateCacheEnabled || sixFaceEnabled;
            this.stateCacheEnabled = stateCacheEnabled;
            this.sixFaceEnabled = sixFaceEnabled;
            this.hasCurrentPos = false;
            this.visibilityCheckDone = false;
            if (!stateCacheEnabled) {
                return;
            }

            BlockPos origin = sectionPos.origin();
            minX = origin.getX();
            minY = origin.getY();
            minZ = origin.getZ();
            if (flags == null) {
                states = new BlockState[4096];
                flags = new byte[4096];
            } else {
                Arrays.fill(flags, UNKNOWN);
            }
        }

        private BlockState stateAt(BlockPos pos, int index) {
            if (flags[index] == UNKNOWN) {
                states[index] = region.getBlockState(pos);
                flags[index] = FETCHED;
            }
            return states[index];
        }

        private void end() {
            active = false;
            stateCacheEnabled = false;
            sixFaceEnabled = false;
            region = null;
            hasCurrentPos = false;
            visibilityCheckDone = false;
        }

        private int indexOrMinusOne(BlockPos pos) {
            int x = pos.getX() - minX;
            int y = pos.getY() - minY;
            int z = pos.getZ() - minZ;
            if (((x | y | z) & ~15) != 0) {
                return -1;
            }
            return (y << 8) | (z << 4) | x;
        }
    }
}
