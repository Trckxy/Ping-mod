package com.example.pingmod.client;

import java.util.Iterator;
import java.util.function.Predicate;

import net.minecraft.client.Minecraft;
import net.minecraft.client.PrioritizeChunkUpdates;
import net.minecraft.client.renderer.ViewArea;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;

/** A one-off, camera-first refresh for settings that change compiled terrain. */
final class SectionRefresh {
    private static final int MAX_COLUMNS = 96;
    private static final int MAX_REBUILDS = 32;
    private static final int MAX_NEARBY = 2;
    private static final long SCAN_NANOS = 500_000L;
    private static final Predicate<BlockState> LEAF = state -> state.getBlock() instanceof LeavesBlock;
    private static final Predicate<BlockState> SOLID = BlockState::isSolidRender;
    private static final Predicate<BlockState> EITHER = SOLID.or(LEAF);

    private final ViewArea view;
    private final boolean solids, leaves;
    private final Predicate<BlockState> affected;
    private final Iterator<BlockPos.MutableBlockPos> columns;
    private int x, z, nextSection;

    SectionRefresh(ViewArea view, boolean solids, boolean leaves, SectionRefresh previous) {
        // Restart at the camera with the union of changes. Otherwise a leaf
        // toggle halfway through a solid pass could strand stale solid meshes.
        if (previous != null && previous.view == view) {
            solids |= previous.solids;
            leaves |= previous.leaves;
        }
        this.solids = solids;
        this.leaves = leaves;
        if (solids && leaves) affected = EITHER;
        else affected = solids ? SOLID : LEAF;
        this.view = view;
        var center = view.getCameraSectionPos();
        // Walk chunk coordinates. The iterator reuses one mutable position.
        var origin = new BlockPos(center.x(), 0, center.z());
        columns = BlockPos.spiralAround(origin, view.getViewDistance(), Direction.EAST, Direction.SOUTH).iterator();
    }

    // Match LevelRenderer.compileSections without constructing a SectionPos
    // and a BlockPos for every dirty mark. The boundary is strictly exclusive.
    static boolean isNearby(BlockPos camera, int x, int y, int z) {
        double dx = (x << 4) + 8 - camera.getX();
        double dy = (y << 4) + 8 - camera.getY();
        double dz = (z << 4) + 8 - camera.getZ();
        return dx * dx + dy * dy + dz * dz < 768.0;
    }

    boolean advance(Minecraft client) {
        // A replacement view builds its own meshes using the current setting.
        if (client.level == null || client.levelRenderer.viewArea() != view) return true;
        var center = view.getCameraSectionPos();
        int radius = view.getViewDistance();
        var source = client.level.getChunkSource();
        int bottom = client.level.getMinSectionY();
        long start = System.nanoTime();
        int remaining = MAX_REBUILDS;
        // NEARBY can compile on the render thread. Only pace our own setting
        // changes, never a player's block update or Minecraft's upload queue.
        int nearbyLeft = MAX_NEARBY;
        BlockPos camera = client.options.prioritizeChunkUpdates().get() == PrioritizeChunkUpdates.NEARBY
            ? client.gameRenderer.mainCamera().blockPosition() : null;
        for (int i = 0; i < MAX_COLUMNS; i++) {
            if (nextSection == 0) {
                if (!columns.hasNext()) return true;
                var column = columns.next();
                x = column.getX();
                z = column.getZ();
            }
            // A moving camera can retire columns before the spiral reaches them.
            if (center != null && (Math.abs(center.x() - x) > radius || Math.abs(center.z() - z) > radius)) {
                nextSection = 0;
                continue;
            }
            // Never load a chunk or keep a chunk reference across ticks.
            var chunk = source.getChunkNow(x, z);
            if (chunk != null) {
                var sections = chunk.getSections();
                for (int index = nextSection; index < sections.length; index++) {
                    var section = sections[index];
                    // Only a solid model can be skipped by six-face. Leaf
                    // settings affect the section emitting each leaf face.
                    if (section.hasOnlyAir() || !section.maybeHas(affected)) continue;
                    client.levelExtractor.setSectionDirty(x, bottom + index, z);
                    if (camera != null && isNearby(camera, x, bottom + index, z)) nearbyLeft--;
                    if (--remaining == 0 || nearbyLeft == 0) {
                        nextSection = index + 1 < sections.length ? index + 1 : 0;
                        return false;
                    }
                }
            }
            nextSection = 0;
            if (System.nanoTime() - start >= SCAN_NANOS) return false;
        }
        return false;
    }
}
