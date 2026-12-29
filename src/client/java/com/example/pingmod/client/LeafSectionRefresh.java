package com.example.pingmod.client;

import java.util.Iterator;
import java.util.function.Predicate;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ViewArea;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;

/** A one-off, camera-first refresh after a change to shared leaf faces. */
final class LeafSectionRefresh {
    private static final int MAX_COLUMNS = 96;
    private static final int MAX_REBUILDS = 32;
    private static final long SCAN_NANOS = 500_000L;
    private static final Predicate<BlockState> LEAF = state -> state.getBlock() instanceof LeavesBlock;

    private final ViewArea view;
    private final Iterator<BlockPos.MutableBlockPos> columns;
    private int x, z, nextSection;

    LeafSectionRefresh(ViewArea view) {
        this.view = view;
        var center = view.getCameraSectionPos();
        // Walk chunk coordinates. The iterator reuses one mutable position.
        var origin = new BlockPos(center.x(), 0, center.z());
        columns = BlockPos.spiralAround(origin, view.getViewDistance(), Direction.EAST, Direction.SOUTH).iterator();
    }

    boolean advance(Minecraft client) {
        // A replacement view builds its own meshes using the current setting.
        if (client.level == null || client.levelRenderer.viewArea() != view) return true;
        var source = client.level.getChunkSource();
        int bottom = client.level.getMinSectionY();
        long start = System.nanoTime();
        int remaining = MAX_REBUILDS;
        for (int i = 0; i < MAX_COLUMNS; i++) {
            if (nextSection == 0) {
                if (!columns.hasNext()) return true;
                var column = columns.next();
                x = column.getX();
                z = column.getZ();
            }
            // Never load a chunk or keep a chunk reference across ticks.
            var chunk = source.getChunkNow(x, z);
            if (chunk != null) {
                var sections = chunk.getSections();
                for (int index = nextSection; index < sections.length; index++) {
                    var section = sections[index];
                    // Only leaves themselves emit the affected faces. Both
                    // sides of a boundary are visited if both contain leaves.
                    if (section.hasOnlyAir() || !section.maybeHas(LEAF)) continue;
                    client.levelExtractor.setSectionDirty(x, bottom + index, z);
                    if (--remaining == 0) {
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
