package com.example.pingmod.client;

import net.minecraft.client.renderer.chunk.RenderSectionRegion;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.state.BlockState;

public final class CoveredBlockCheck {
    private static final byte NON_SOLID = 1;
    private static final byte SOLID = 2;

    // Keep only idle scratch space on the worker, never a world or an active compile.
    private static final ThreadLocal<CoveredBlockCheck> SPARE = new ThreadLocal<>();
    private final byte[] solidRender = new byte[4096];
    private final BlockPos.MutableBlockPos neighborPos = new BlockPos.MutableBlockPos();
    private int minX;
    private int minY;
    private int minZ;

    private CoveredBlockCheck() {}

    public static CoveredBlockCheck acquire(SectionPos section) {
        CoveredBlockCheck check = SPARE.get();
        if (check == null) {
            check = new CoveredBlockCheck();
        } else {
            SPARE.set(null);
            java.util.Arrays.fill(check.solidRender, (byte) 0);
        }
        check.minX = section.minBlockX();
        check.minY = section.minBlockY();
        check.minZ = section.minBlockZ();
        return check;
    }

    public void release() {
        SPARE.set(this);
    }

    public boolean isCovered(RenderSectionRegion region, BlockPos currentPos, BlockState state) {
        int x = currentPos.getX() - minX;
        int y = currentPos.getY() - minY;
        int z = currentPos.getZ() - minZ;
        if (((x | y | z) & ~15) != 0) {
            return false;
        }

        int index = (y << 8) | (z << 4) | x;
        // Let Minecraft draw non-solid models, which can extend outside their cell.
        // Still remember the opening for adjacent solid blocks.
        if (!state.isSolidRender()) {
            solidRender[index] = NON_SOLID;
            return false;
        }
        solidRender[index] = SOLID;
        // X advances first, so the west neighbor is often already known.
        if (x > 0 && solidRender[index - 1] == NON_SOLID) return false;

        // Unknown neighbors still need checking. Never wrap across section edges.
        return solid(region, currentPos, y == 15 ? -1 : index + 256, 0, 1, 0)
            && solid(region, currentPos, x == 15 ? -1 : index + 1, 1, 0, 0)
            && solid(region, currentPos, x == 0 ? -1 : index - 1, -1, 0, 0)
            && solid(region, currentPos, z == 15 ? -1 : index + 16, 0, 0, 1)
            && solid(region, currentPos, z == 0 ? -1 : index - 16, 0, 0, -1)
            && solid(region, currentPos, y == 0 ? -1 : index - 256, 0, -1, 0);
    }

    private boolean solid(RenderSectionRegion region, BlockPos currentPos, int index, int dx, int dy, int dz) {
        if (index >= 0) {
            byte cached = solidRender[index];
            if (cached != 0) return cached == SOLID;
        }
        neighborPos.setWithOffset(currentPos, dx, dy, dz);
        boolean solid = region.getBlockState(neighborPos).isSolidRender();
        if (index >= 0) {
            solidRender[index] = solid ? SOLID : NON_SOLID;
        }
        return solid;
    }
}
