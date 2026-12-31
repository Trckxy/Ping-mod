package com.example.pingmod.client;

import java.util.Arrays;
import java.util.List;

import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import net.minecraft.client.renderer.chunk.SectionMesh;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher.RenderSection;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Render-thread only. Each draw pass starts with no occluders. */
public final class CameraBlockCulling {
    private static final double HALF = 8.0;
    private static final double MARGIN = 1.0;
    private static final double TARGET = HALF + MARGIN;
    private static final double MAX_SLOPE = (HALF - MARGIN) / HALF;
    private static final double EDGE_EPSILON = 1.0e-7;
    private static final int RANGE = 48;
    private static final int SPAN = 2 * RANGE;
    // At most seven standard section centers per axis fit in this search cube.
    private static final int CENTERS_PER_AXIS = SPAN / 16 + 1;

    // Along a signed axis, depths in (9, 48] fit at most three section planes.
    // At depths <=16, <=32, <=48 the inset faces allow at most 2, 4, 6
    // centers per lateral axis. 2² + 4² + 6² = 56, so one long fits each direction.
    private static final int BINS = 32;
    private static final int EDGE_FILTER_THRESHOLD = 16;
    private final Barrier[] barriers = new Barrier[6 * Long.SIZE];
    private final int[] sizes = new int[6];
    private final long[] slopesU = new long[6 * BINS];
    private final long[] slopesV = new long[6 * BINS];
    private Barrier first;
    private Direction.Axis firstAxis;
    private int firstSign;
    private int count;
    private double x, y, z;
    private long now, fadeDuration;
    private int minX, minY, minZ;

    public boolean begin(CameraRenderState camera, long now, long fadeDuration) {
        this.now = now;
        this.fadeDuration = fadeDuration;
        if (count != 0) Arrays.fill(sizes, 0);
        count = 0;
        if (camera == null || !camera.initialized || !camera.smartCull || camera.isFrustumCaptured
                || camera.isPanoramicMode || camera.cullFrustum == null || camera.pos == null) return false;
        // The projected slopes below require a perspective camera.
        if (camera.projectionMatrix == null || camera.projectionMatrix.m33() != 0
                || camera.projectionMatrix.m23() != -1) return false;
        Vec3 pos = camera.pos;
        x = pos.x;
        y = pos.y;
        z = pos.z;
        return Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(z);
    }

    public boolean hasBarriers() {
        return count != 0;
    }

    public static boolean isStandardMesh(SectionMesh mesh) {
        return mesh != null && mesh.getClass() == CompiledSectionMesh.class;
    }

    // The standard mesh stores a draw only for layers it actually built.
    // Filter before vanilla asks the GPU allocator for each layer's buffers.
    // Read the current mesh each time so closing or replacing it needs no invalidation.
    public static ChunkSectionLayer[] drawLayers(SectionMesh mesh) {
        int mask = mesh.isEmpty(ChunkSectionLayer.SOLID) ? 0 : 1;
        if (!mesh.isEmpty(ChunkSectionLayer.CUTOUT)) mask |= 2;
        if (!mesh.isEmpty(ChunkSectionLayer.TRANSLUCENT)) mask |= 4;
        return Layers.BY_MASK[mask];
    }

    private static final class Layers {
        private static final ChunkSectionLayer S = ChunkSectionLayer.SOLID;
        private static final ChunkSectionLayer C = ChunkSectionLayer.CUTOUT;
        private static final ChunkSectionLayer T = ChunkSectionLayer.TRANSLUCENT;
        private static final ChunkSectionLayer[][] BY_MASK = {
            {}, {S}, {C}, {S, C}, {T}, {S, T}, {C, T}, {S, C, T}
        };
    }

    // Both the projection and the padding assume a vanilla 16-block cube.
    // Custom bounds can expose geometry outside that cube or leave gaps in it.
    private static boolean standardBounds(AABB box) {
        return Math.abs(box.maxX - box.minX - 16.0) < EDGE_EPSILON
            && Math.abs(box.maxY - box.minY - 16.0) < EDGE_EPSILON
            && Math.abs(box.maxZ - box.minZ - 16.0) < EDGE_EPSILON;
    }

    public boolean hidden(AABB box) {
        return count != 0 && insideShadow(box) && standardBounds(box);
    }

    private boolean insideShadow(AABB box) {
        // Vanilla already selected sections with a padded frustum. A second,
        // tighter frustum test can cut off terrain at the edge during view bob.
        double dx = box.minX + HALF - x;
        double dy = box.minY + HALF - y;
        double dz = box.minZ + HALF - z;
        if (count == 1) {
            if (firstAxis == Direction.Axis.X) return first.covers(firstSign * dx, dy, dz);
            if (firstAxis == Direction.Axis.Y) return first.covers(firstSign * dy, dz, dx);
            return first.covers(firstSign * dz, dx, dy);
        }

        double ax = Math.abs(dx), ay = Math.abs(dy), az = Math.abs(dz);
        // A ray crossing both inset faces can move at most 14 blocks sideways
        // over 16 blocks of depth. Only its dominant direction can block it.
        if (ax >= az) {
            if (ax >= ay) return covered(dx > 0 ? Direction.EAST : Direction.WEST, ax, dy, dz);
        } else if (az > ay) {
            return covered(dz > 0 ? Direction.SOUTH : Direction.NORTH, az, dx, dy);
        }
        return covered(dy > 0 ? Direction.UP : Direction.DOWN, ay, dz, dx);
    }

    private boolean covered(Direction direction, double depth, double u, double v) {
        int dir = direction.ordinal();
        int size = sizes[dir];
        // A wall starts beyond TARGET and its far face is HALF farther.
        // Even the nearest possible wall cannot hide a section this close.
        if (size == 0 || depth <= TARGET + HALF + TARGET) return false;
        int base = dir * Long.SIZE;
        if (size == 1) return barriers[base].covers(depth, u, v);
        // For sparse directions the center alone is cheaper. With many walls,
        // require the same wall to span both edges of the padded middle slice
        // on both axes. Only covers() can decide to hide the whole section.
        int offset = dir * BINS;
        double invDepth = 1.0 / depth;
        long candidates;
        if (size < EDGE_FILTER_THRESHOLD) {
            candidates = slopesU[offset + bin(u * invDepth)] & slopesV[offset + bin(v * invDepth)];
        } else {
            candidates = slopesU[offset + bin((u - TARGET) * invDepth)]
                    & slopesU[offset + bin((u + TARGET) * invDepth)]
                    & slopesV[offset + bin((v - TARGET) * invDepth)]
                    & slopesV[offset + bin((v + TARGET) * invDepth)];
        }
        while (candidates != 0) {
            if (barriers[base + Long.numberOfTrailingZeros(candidates)].covers(depth, u, v)) return true;
            candidates &= candidates - 1;
        }
        return false;
    }

    private static int bin(double slope) {
        return Math.clamp((int) ((slope + 1) * (BINS / 2)), 0, BINS - 1);
    }

    private void index(int offset, Barrier b, long bit) {
        int end = offset + bin(b.maxU);
        for (int i = offset + bin(b.minU); i <= end; i++) slopesU[i] |= bit;
        end = offset + bin(b.maxV);
        for (int i = offset + bin(b.minV); i <= end; i++) slopesV[i] |= bit;
    }

    // Called with the dispatcher locked, before vanilla iterates the same list.
    // Do not sort it: transparent layers depend on the original draw order.
    public void collect(List<RenderSection> sections, SectionRenderDispatcher dispatcher) {
        for (int i = 0, total = sections.size(); i < total; i++) {
            RenderSection section = sections.get(i);
            AABB box = section.getBoundingBox();
            double dx = box.minX + HALF - x;
            if (Math.abs(dx) > RANGE) continue;
            double dz = box.minZ + HALF - z;
            if (Math.abs(dz) > RANGE) continue;
            consider(section, null, box, dx, box.minY + HALF - y, dz, dispatcher);
        }
    }

    public boolean prepareNearby(int sectionCount) {
        if (sectionCount <= CENTERS_PER_AXIS * CENTERS_PER_AXIS * CENTERS_PER_AXIS) return false;
        // Section origins are integer coordinates. Round outwards here and
        // keep the exact distance test for the few candidates inside the cube.
        minX = (int) Math.floor(x - HALF - RANGE);
        minY = (int) Math.floor(y - HALF - RANGE);
        minZ = (int) Math.floor(z - HALF - RANGE);
        return true;
    }

    // Vanilla already read the origin and mesh. Defer the bounds lookup until
    // the mesh actually blocks a direction, then verify the real bounds below.
    public void collectNearby(RenderSection section, SectionMesh mesh, BlockPos origin,
                              SectionRenderDispatcher dispatcher) {
        // An unsigned comparison also rejects coordinates below the minimum.
        int ox = origin.getX();
        if (Integer.compareUnsigned(ox - minX, SPAN) > 0) return;
        int oz = origin.getZ();
        if (Integer.compareUnsigned(oz - minZ, SPAN) > 0) return;
        int oy = origin.getY();
        if (Integer.compareUnsigned(oy - minY, SPAN) > 0) return;
        consider(section, mesh, null, ox + HALF - x, oy + HALF - y, oz + HALF - z, dispatcher);
    }

    private void consider(RenderSection section, SectionMesh currentMesh, AABB box,
                          double dx, double dy, double dz, SectionRenderDispatcher dispatcher) {
        double ax = Math.abs(dx), ay = Math.abs(dy), az = Math.abs(dz);
        double depth = Math.max(ax, Math.max(ay, az));
        if (depth <= TARGET || depth > RANGE) return;

        Direction direction;
        double u, v;
        if (depth == ax) {
            direction = dx > 0 ? Direction.EAST : Direction.WEST;
            u = dy;
            v = dz;
        } else if (depth == ay) {
            direction = dy > 0 ? Direction.UP : Direction.DOWN;
            u = dz;
            v = dx;
        } else {
            direction = dz > 0 ? Direction.SOUTH : Direction.NORTH;
            u = dx;
            v = dy;
        }
        // At a steeper angle the two inset faces cannot overlap in the
        // camera view. A tangent has zero width and cannot hide a section.
        if (Math.max(Math.abs(u), Math.abs(v)) >= depth * MAX_SLOPE) return;
        SectionMesh mesh = currentMesh != null ? currentMesh : section.getSectionMesh();
        if (!isStandardMesh(mesh) || mesh.facesCanSeeEachother(direction, direction.getOpposite())) return;
        if (box == null) {
            box = section.getBoundingBox();
            if (dx != box.minX + HALF - x || dy != box.minY + HALF - y || dz != box.minZ + HALF - z) return;
        }
        if (!standardBounds(box)) return;
        checkWall(section, mesh, direction, depth, u, v, dispatcher);
    }

    private void checkWall(RenderSection section, SectionMesh mesh, Direction direction,
                           double depth, double u, double v, SectionRenderDispatcher dispatcher) {
        var draw = mesh.getSectionDraw(ChunkSectionLayer.SOLID);
        if (draw == null || draw.indexCount() <= 0 || section.getVisibility(now, fadeDuration) != 1.0F) return;
        int dir = direction.ordinal();
        int size = sizes[dir];
        if (size == Long.SIZE) return;
        int base = dir * Long.SIZE;
        Barrier b = barriers[base + size];
        if (b == null) barriers[base + size] = b = new Barrier();
        if (!b.set(depth, u, v)) return;

        // Only compare against a wall already confirmed ready this pass.
        // A narrower shadow starting farther away cannot hide another section.
        // One comparison keeps collection linear even in dense terrain.
        if (size != 0 && barriers[base].containsShadow(b)) return;

        // A compiled mesh can still be waiting for its GPU buffers.
        var slice = dispatcher.getRenderSectionSlice(mesh, ChunkSectionLayer.SOLID);
        if (slice == null || slice.vertexBuffer() == null
                || (draw.hasCustomIndexBuffer() && slice.indexBuffer() == null)) return;
        register(direction, b);
    }

    private void register(Direction direction, Barrier b) {
        int dir = direction.ordinal();
        int size = sizes[dir]++;
        if (count++ == 0) {
            first = b;
            firstAxis = direction.getAxis();
            firstSign = direction.getAxisDirection().getStep();
        }
        if (size == 0) return;
        int offset = dir * BINS;
        if (size == 1) {
            Arrays.fill(slopesU, offset, offset + BINS, 0);
            Arrays.fill(slopesV, offset, offset + BINS, 0);
            index(offset, barriers[dir * Long.SIZE], 1L);
        }
        index(offset, b, 1L << size);
    }

    private static final class Barrier {
        double minDepth, minU, maxU, minV, maxV;
        double padMinU, padMaxU, padMinV, padMaxV;

        boolean set(double depth, double u, double v) {
            // Intersect both faces' angular spans to exclude rays escaping a side.
            double near = depth - HALF;
            double far = depth + HALF;
            double radius = HALF - MARGIN;
            // Both depths are positive. A positive lower edge is tightest
            // at the near face, a negative one at the far face. Upper edges
            // use the opposite choice. Divide once per edge.
            minU = (u - radius) / (u > radius ? near : far);
            maxU = (u + radius) / (u < -radius ? near : far);
            minV = (v - radius) / (v > radius ? near : far);
            maxV = (v + radius) / (v < -radius ? near : far);
            if (minU >= maxU || minV >= maxV) return false;

            // A target extends TARGET blocks along both depth and lateral axes.
            // Fold both extents into the plane offsets once per barrier.
            padMinU = EDGE_EPSILON + TARGET * (1 + Math.abs(minU));
            padMaxU = EDGE_EPSILON + TARGET * (1 + Math.abs(maxU));
            padMinV = EDGE_EPSILON + TARGET * (1 + Math.abs(minV));
            padMaxV = EDGE_EPSILON + TARGET * (1 + Math.abs(maxV));
            minDepth = far + TARGET;
            return true;
        }

        boolean containsShadow(Barrier other) {
            return minDepth <= other.minDepth
                && minU <= other.minU && maxU >= other.maxU
                && minV <= other.minV && maxV >= other.maxV;
        }

        boolean covers(double depth, double u, double v) {
            return depth > minDepth
                && u > minU * depth + padMinU && u < maxU * depth - padMaxU
                && v > minV * depth + padMinV && v < maxV * depth - padMaxV;
        }
    }
}
