package com.example.pingmod.client;

import java.util.Arrays;

import net.minecraft.client.renderer.chunk.SectionMesh;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Render-thread only. Each draw pass starts with no occluders. */
public final class CameraBlockCulling {
    private static final double HALF = 8.0;
    private static final double MARGIN = 1.0;
    private static final double TARGET = HALF + MARGIN;
    private static final double EDGE_EPSILON = 1.0e-7;
    private final Barrier[] barriers = {new Barrier(), new Barrier(), new Barrier(),
            new Barrier(), new Barrier(), new Barrier()};
    private final Barrier[] byDirection = new Barrier[6];
    private Direction.Axis firstAxis;
    private int firstSign;
    private int count;
    private double x, y, z;

    public boolean begin(CameraRenderState camera) {
        if (count != 0) Arrays.fill(byDirection, null);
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

    public boolean hidden(AABB box) {
        // Vanilla already selected sections with a padded frustum. A second,
        // tighter frustum test can cut off terrain at the edge during view bob.
        if (count == 0) return false;
        double dx = box.minX + HALF - x;
        double dy = box.minY + HALF - y;
        double dz = box.minZ + HALF - z;
        if (count == 1) {
            Barrier first = barriers[0];
            if (firstAxis == Direction.Axis.X) return first.covers(firstSign * dx, dy, dz);
            if (firstAxis == Direction.Axis.Y) return first.covers(firstSign * dy, dz, dx);
            return first.covers(firstSign * dz, dx, dy);
        }

        double ax = Math.abs(dx), ay = Math.abs(dy), az = Math.abs(dz);
        // A ray crossing both inset faces can move at most 14 blocks sideways
        // over 16 blocks of depth. Only its dominant direction can block it.
        if (ax >= ay && ax >= az) return covered(dx > 0 ? Direction.EAST : Direction.WEST, ax, dy, dz);
        if (ay >= az) return covered(dy > 0 ? Direction.UP : Direction.DOWN, ay, dz, dx);
        return covered(dz > 0 ? Direction.SOUTH : Direction.NORTH, az, dx, dy);
    }

    private boolean covered(Direction direction, double depth, double u, double v) {
        for (Barrier b = byDirection[direction.ordinal()]; b != null; b = b.next) {
            if (b.covers(depth, u, v)) return true;
        }
        return false;
    }

    // Only use nearby solid terrain that vanilla actually submitted this pass.
    public void consider(AABB box, SectionMesh mesh) {
        if (count == barriers.length) return;
        double dx = box.minX + HALF - x;
        double dy = box.minY + HALF - y;
        double dz = box.minZ + HALF - z;
        double ax = Math.abs(dx), ay = Math.abs(dy), az = Math.abs(dz);
        double depth = Math.max(ax, Math.max(ay, az));
        if (depth <= TARGET || depth > 48) return;
        if (depth == ax) {
            add(mesh, dx > 0 ? Direction.EAST : Direction.WEST, ax, dy, dz);
        } else if (depth == ay) {
            add(mesh, dy > 0 ? Direction.UP : Direction.DOWN, ay, dz, dx);
        } else {
            add(mesh, dz > 0 ? Direction.SOUTH : Direction.NORTH, az, dx, dy);
        }
    }

    private void add(SectionMesh mesh, Direction direction, double depth, double u, double v) {
        if (mesh.facesCanSeeEachother(direction, direction.getOpposite())) return;
        Barrier b = barriers[count];
        if (!b.set(depth, u, v)) return;
        if (count == 0) {
            firstAxis = direction.getAxis();
            firstSign = direction.getAxisDirection().getStep();
        }
        int index = direction.ordinal();
        b.next = byDirection[index];
        byDirection[index] = b;
        count++;
    }

    private static final class Barrier {
        Barrier next;
        double minDepth, minU, maxU, minV, maxV;
        double padMinU, padMaxU, padMinV, padMaxV;

        boolean set(double depth, double u, double v) {
            // Intersect both faces' angular spans to exclude rays escaping a side.
            double near = depth - HALF;
            double far = depth + HALF;
            double radius = HALF - MARGIN;
            minU = Math.max((u - radius) / near, (u - radius) / far);
            maxU = Math.min((u + radius) / near, (u + radius) / far);
            minV = Math.max((v - radius) / near, (v - radius) / far);
            maxV = Math.min((v + radius) / near, (v + radius) / far);
            if (minU >= maxU || minV >= maxV) return false;

            // A target extends TARGET blocks along both depth and lateral axes.
            // Fold both extents into the plane offsets once per barrier.
            minDepth = far + TARGET;
            padMinU = EDGE_EPSILON + TARGET * (1 + Math.abs(minU));
            padMaxU = EDGE_EPSILON + TARGET * (1 + Math.abs(maxU));
            padMinV = EDGE_EPSILON + TARGET * (1 + Math.abs(minV));
            padMaxV = EDGE_EPSILON + TARGET * (1 + Math.abs(maxV));
            return true;
        }

        boolean covers(double depth, double u, double v) {
            return depth > minDepth
                && u > minU * depth + padMinU && u < maxU * depth - padMaxU
                && v > minV * depth + padMinV && v < maxV * depth - padMaxV;
        }
    }
}
