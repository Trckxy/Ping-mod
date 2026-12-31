package com.example.pingmod.client;

import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.block.dispatch.SingleVariant;
import net.minecraft.client.renderer.chunk.RenderSectionRegion;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.MangroveLeavesBlock;
import net.minecraft.world.level.block.TintedParticleLeavesBlock;
import net.minecraft.world.level.block.UntintedParticleLeavesBlock;
import net.minecraft.world.level.block.state.BlockState;

public final class CoveredBlockCheck {
    private static final byte UNKNOWN = 0;
    private static final byte SOLID = 1;
    // Every value >= NON_SOLID is an opening for the solid-block check.
    private static final byte NON_SOLID = 2;
    // The low bit marks both kinds of neighbor that hide a leaf face.
    // A leaf must still count as non-solid when checking a stone model.
    private static final byte LEAF = NON_SOLID | SOLID;
    private static final int WEST = 1 << Direction.WEST.ordinal();
    private static final int DOWN = 1 << Direction.DOWN.ordinal();
    private static final int NORTH = 1 << Direction.NORTH.ordinal();

    // Keep only idle scratch space on the worker, never a world or an active compile.
    private static final ThreadLocal<CoveredBlockCheck> SPARE = new ThreadLocal<>();
    private final byte[] solidRender = new byte[4096];
    private final BlockPos.MutableBlockPos neighborPos = new BlockPos.MutableBlockPos();
    private LeafModel leafModel;
    private boolean filterLeaves;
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
        // If disabled at the start, use Fabric's normal face checks throughout.
        check.filterLeaves = VisibilityConfig.shouldCullLeaves();
        check.minX = section.minBlockX();
        check.minY = section.minBlockY();
        check.minZ = section.minBlockZ();
        return check;
    }

    public void release() {
        if (leafModel != null) leafModel.clear();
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
        if (west >= NON_SOLID) return false;
        int belowIndex = y == 0 ? -1 : index - 256;
        byte below = cached(belowIndex);
        if (below >= NON_SOLID) return false;
        int northIndex = z == 0 ? -1 : index - 16;
        byte north = cached(northIndex);
        if (north >= NON_SOLID) return false;

        // Keep the normal lookup order for unknowns, including section edges.
        return solid(region, currentPos, y == 15 ? -1 : index + 256, 0, 1, 0)
            && solid(region, currentPos, x == 15 ? -1 : index + 1, 1, 0, 0)
            && (west == SOLID || readFromRegion(region, currentPos, westIndex, -1, 0, 0))
            && solid(region, currentPos, z == 15 ? -1 : index + 16, 0, 0, 1)
            && (north == SOLID || readFromRegion(region, currentPos, northIndex, 0, 0, -1))
            && (below == SOLID || readFromRegion(region, currentPos, belowIndex, 0, -1, 0));
    }

    // Fabric routes section meshes through its own renderer. Pass proven
    // faces through its cull predicate and leave other model types alone.
    public BlockStateModel filterLeafModel(BlockStateModel model, BlockPos pos, BlockState state) {
        if (!filterLeaves) return model;
        var block = state.getBlock();
        if (!(block instanceof LeavesBlock) || !(model instanceof SingleVariant)) return model;
        int hidden = knownHiddenLeafFaces(pos, block.getClass());
        if (hidden == 0) return model;
        if (leafModel == null) leafModel = new LeafModel();
        return leafModel.prepare(model, hidden);
    }

    private int knownHiddenLeafFaces(BlockPos pos, Class<?> type) {
        // Modded subclasses can override skipRendering.
        if (type != LeavesBlock.class && type != TintedParticleLeavesBlock.class
                && type != UntintedParticleLeavesBlock.class && type != MangroveLeavesBlock.class) return 0;
        int x = pos.getX() - minX;
        int y = pos.getY() - minY;
        int z = pos.getZ() - minZ;
        if (((x | y | z) & ~15) != 0) return 0;
        int index = (y << 8) | (z << 4) | x;
        if (solidRender[index] != NON_SOLID) return 0;
        solidRender[index] = LEAF;
        // A solid-render state has full face occlusion. Reuse it just like
        // a known leaf. Leave unknown and cross-section faces to Fabric.
        int mask = 0;
        if (x > 0) mask |= (solidRender[index - 1] & SOLID) * WEST;
        if (y > 0) mask |= (solidRender[index - 256] & SOLID) * DOWN;
        if (z > 0) mask |= (solidRender[index - 16] & SOLID) * NORTH;
        return mask;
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
