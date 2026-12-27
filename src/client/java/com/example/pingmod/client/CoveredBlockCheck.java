package com.example.pingmod.client;

import net.minecraft.client.renderer.chunk.RenderSectionRegion;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.state.BlockState;

public final class CoveredBlockCheck {
    private static final byte UNKNOWN = 0;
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
            java.util.Arrays.fill(check.solidRender, UNKNOWN);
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

        // The compiler normally visits west, below and north first. An opening
        // on any of those sides rules out culling before we read the region.
        int westIndex = x == 0 ? -1 : index - 1;
        byte west = cached(westIndex);
        if (west == NON_SOLID) return false;
        int belowIndex = y == 0 ? -1 : index - 256;
        byte below = cached(belowIndex);
        if (below == NON_SOLID) return false;
        int northIndex = z == 0 ? -1 : index - 16;
        byte north = cached(northIndex);
        if (north == NON_SOLID) return false;

        // Keep the normal lookup order for unknowns, including section edges.
        return solid(region, currentPos, y == 15 ? -1 : index + 256, 0, 1, 0)
            && solid(region, currentPos, x == 15 ? -1 : index + 1, 1, 0, 0)
            && (west == SOLID || readFromRegion(region, currentPos, westIndex, -1, 0, 0))
            && solid(region, currentPos, z == 15 ? -1 : index + 16, 0, 0, 1)
            && (north == SOLID || readFromRegion(region, currentPos, northIndex, 0, 0, -1))
            && (below == SOLID || readFromRegion(region, currentPos, belowIndex, 0, -1, 0));
    }

    private byte cached(int index) {
        return index < 0 ? UNKNOWN : solidRender[index];
    }

    private boolean solid(RenderSectionRegion region, BlockPos currentPos, int index, int dx, int dy, int dz) {
        byte value = cached(index);
        if (value != UNKNOWN) return value == SOLID;
        return readFromRegion(region, currentPos, index, dx, dy, dz);
    }

    private boolean readFromRegion(RenderSectionRegion region, BlockPos currentPos, int index, int dx, int dy, int dz) {
        neighborPos.setWithOffset(currentPos, dx, dy, dz);
        boolean solid = region.getBlockState(neighborPos).isSolidRender();
        if (index >= 0) {
            solidRender[index] = solid ? SOLID : NON_SOLID;
        }
        return solid;
    }
}
