package com.example.pingmod.client;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;

public final class BlockEntityOcclusionCheck {
    // This cache resets every tick; cap unusually dense single-tick scenes.
    private static final int MAX_CACHE_ENTRIES_PER_TICK = 512;
    // Only the client thread owns these references. Other threads render normally.
    private static Level currentLevel;
    private static int retryTicks;
    private static OcclusionCache cache;

    private BlockEntityOcclusionCheck() {
    }

    public static void clearCache() {
        currentLevel = null;
        cache = null;
        retryTicks = 0;
    }

    public static void pauseAfterFailure() {
        cache = null;
        retryTicks = 20;
    }

    public static void updateContext(Level level) {
        if (currentLevel != level) {
            cache = null;
            currentLevel = level;
            retryTicks = 0;
        } else if (retryTicks > 0) {
            retryTicks--;
        } else if (cache != null && !cache.visible.isEmpty()) {
            // Expire entries even when no block entities render in the next tick.
            cache.visible.clear();
        }
    }

    public static boolean isFullyOccluded(BlockEntity blockEntity) {
        Minecraft client = Minecraft.getInstance();
        if (!client.isSameThread() || retryTicks > 0 || client.player == null || client.player.isSpectator()) return false;
        Level level = currentLevel;
        if (level == null || client.level != level || blockEntity.getLevel() != level || blockEntity.isRemoved()) return false;

        OcclusionCache active = cache;
        if (active == null) {
            active = new OcclusionCache();
            cache = active;
        }
        // A neighbor can disappear between frames in the same tick. Only reuse
        // visible results so an exposed block entity renders immediately.
        if (active.visible.contains(blockEntity)) return false;

        BlockPos pos = blockEntity.getBlockPos();
        if (pos == null) return false;
        if (checkFullyOccluded(level, pos, active.neighbor)) return true;
        if (active.visible.size() < MAX_CACHE_ENTRIES_PER_TICK) {
            active.visible.add(blockEntity);
        }
        return false;
    }

    static boolean neighborsShareChunk(BlockPos pos) {
        int x = pos.getX() & 15;
        int z = pos.getZ() & 15;
        return x > 0 && x < 15 && z > 0 && z < 15;
    }

    private static boolean checkFullyOccluded(Level level, BlockPos pos, BlockPos.MutableBlockPos neighbor) {
        neighbor.setWithOffset(pos, 0, 1, 0);
        BlockGetter blocks = level;
        // Resolve the loaded column once. At edges or in custom worlds
        // the level must resolve each neighbor independently.
        if (level.getClass() == ClientLevel.class && neighborsShareChunk(pos)) {
            // Level returns air outside build height, even in debug worlds.
            if (!level.isInValidBounds(neighbor) || pos.getY() <= level.getMinY()) return false;
            blocks = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
            if (blocks == null) return false;
        }
        // Never retain a chunk or a hidden result across calls.
        if (!blocks.getBlockState(neighbor).isSolidRender()) {
            return false;
        }
        neighbor.setWithOffset(pos, 1, 0, 0);
        if (!blocks.getBlockState(neighbor).isSolidRender()) {
            return false;
        }
        neighbor.setWithOffset(pos, -1, 0, 0);
        if (!blocks.getBlockState(neighbor).isSolidRender()) {
            return false;
        }
        neighbor.setWithOffset(pos, 0, 0, 1);
        if (!blocks.getBlockState(neighbor).isSolidRender()) {
            return false;
        }
        neighbor.setWithOffset(pos, 0, 0, -1);
        if (!blocks.getBlockState(neighbor).isSolidRender()) {
            return false;
        }
        neighbor.setWithOffset(pos, 0, -1, 0);
        return blocks.getBlockState(neighbor).isSolidRender();
    }

    private static final class OcclusionCache {
        private final BlockPos.MutableBlockPos neighbor = new BlockPos.MutableBlockPos();
        private final Set<BlockEntity> visible = Collections.newSetFromMap(new IdentityHashMap<>());
    }
}
