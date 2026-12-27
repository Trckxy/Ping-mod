package com.example.pingmod.client;

import net.minecraft.client.renderer.chunk.SectionMesh;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Render-thread only. Each draw pass starts with no occluders. */
public final class CameraBlockCulling {
    private static final double MARGIN = 1.0;
    private final Barrier[] barriers = {new Barrier(), new Barrier(), new Barrier(),
            new Barrier(), new Barrier(), new Barrier()};
    private int count;
    private double x, y, z;

    public boolean begin(CameraRenderState camera) {
        count = 0;
        if (camera == null || !camera.initialized || !camera.smartCull || camera.isFrustumCaptured
                || camera.isPanoramicMode || camera.cullFrustum == null || camera.pos == null) return false;
        Vec3 pos = camera.pos;
        x = pos.x;
        y = pos.y;
        z = pos.z;
        return Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(z);
    }

    public boolean hidden(AABB box, CameraRenderState camera) {
        if (box.contains(x, y, z)) return false;
        if (!camera.cullFrustum.isVisible(box)) return true;
        if (count == 0) return false;
        double dx = box.minX + 8 - x;
        double dy = box.minY + 8 - y;
        double dz = box.minZ + 8 - z;
        for (int i = 0; i < count; i++) {
            Barrier b = barriers[i];
            boolean covered = switch (b.axis) {
                case 0 -> b.covers(dx, dy, dz);
                case 1 -> b.covers(dy, dz, dx);
                default -> b.covers(dz, dx, dy);
            };
            if (covered) return true;
        }
        return false;
    }

    // Only use nearby solid terrain that vanilla actually submitted this pass.
    public void consider(AABB box, SectionMesh mesh) {
        if (count == barriers.length) return;
        double dx = box.minX + 8 - x;
        double dy = box.minY + 8 - y;
        double dz = box.minZ + 8 - z;
        double ax = Math.abs(dx), ay = Math.abs(dy), az = Math.abs(dz);
        double depth = Math.max(ax, Math.max(ay, az));
        if (depth <= 9 || depth > 48) return;
        Barrier b = barriers[count];
        boolean added;
        if (depth == ax) {
            added = b.set(0, dx, dy, dz, mesh, Direction.WEST, Direction.EAST);
        } else if (depth == ay) {
            added = b.set(1, dy, dz, dx, mesh, Direction.DOWN, Direction.UP);
        } else {
            added = b.set(2, dz, dx, dy, mesh, Direction.NORTH, Direction.SOUTH);
        }
        if (added) count++;
    }

    private static final class Barrier {
        int axis, sign;
        double far, minU, maxU, minV, maxV;

        boolean set(int axis, double depth, double u, double v, SectionMesh mesh, Direction a, Direction b) {
            if (mesh.facesCanSeeEachother(a, b)) return false;
            // No open path connects these two faces. Intersect the angular spans
            // of BOTH faces so a ray escaping through a side never counts.
            double near = Math.abs(depth) - 8;
            far = near + 16;
            double radius = 8 - MARGIN;
            minU = Math.max((u - radius) / near, (u - radius) / far);
            maxU = Math.min((u + radius) / near, (u + radius) / far);
            minV = Math.max((v - radius) / near, (v - radius) / far);
            maxV = Math.min((v + radius) / near, (v + radius) / far);
            this.axis = axis;
            sign = depth > 0 ? 1 : -1;
            return minU < maxU && minV < maxV;
        }

        boolean covers(double depth, double u, double v) {
            // Test the entire padded target, including its far corners.
            double radius = 8 + MARGIN;
            double front = sign * depth - radius;
            if (front <= far) return false;
            double back = front + 2 * radius;
            return u - radius > minU * (minU > 0 ? back : front)
                && u + radius < maxU * (maxU < 0 ? back : front)
                && v - radius > minV * (minV > 0 ? back : front)
                && v + radius < maxV * (maxV < 0 ? back : front);
        }
    }
}
