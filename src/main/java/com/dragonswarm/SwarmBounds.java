package com.dragonswarm;

/** Cylinder arena: soft push-back near the limits, hard clamp as a last resort. */
public final class SwarmBounds {
    private final SwarmConfig c;

    public SwarmBounds(SwarmConfig c) { this.c = c; }

    private static double smooth(double t) {
        t = Math.max(0, Math.min(1, t));
        return t * t * (3 - 2 * t);
    }

    public boolean inside(V3 p) {
        return Math.hypot(p.x() - c.centerX, p.z() - c.centerZ) <= c.radius
                && p.y() <= c.topY && p.y() >= c.bottomY;
    }

    /** Inward steering vector, magnitude 0..1, ramping smoothly from softPushStart to the limit. */
    public V3 push(V3 p) {
        double dx = p.x() - c.centerX, dz = p.z() - c.centerZ;
        double r = Math.hypot(dx, dz);
        double startR = c.softPushStart * c.radius;
        double ix = 0, iz = 0;
        if (r > startR && r > 1e-6) {
            double s = smooth((r - startR) / Math.max(1, c.radius - startR));
            ix = -dx / r * s;
            iz = -dz / r * s;
        }
        double mid = (c.topY + c.bottomY) / 2, half = (c.topY - c.bottomY) / 2;
        double dy = p.y() - mid, ady = Math.abs(dy);
        double startY = c.softPushStart * half;
        double iy = 0;
        if (ady > startY) {
            iy = -Math.signum(dy) * smooth((ady - startY) / Math.max(1, half - startY));
        }
        return new V3(ix, iy, iz);
    }

    public V3 clampPoint(V3 p) {
        double dx = p.x() - c.centerX, dz = p.z() - c.centerZ;
        double r = Math.hypot(dx, dz);
        double x = p.x(), z = p.z();
        if (r > c.radius && r > 1e-6) {
            x = c.centerX + dx / r * c.radius;
            z = c.centerZ + dz / r * c.radius;
        }
        double y = Math.max(c.bottomY, Math.min(c.topY, p.y()));
        return new V3(x, y, z);
    }

    /** Removes the outward component of velocity at a clamped position. */
    public V3 cancelOutward(V3 pos, V3 vel) {
        double dx = pos.x() - c.centerX, dz = pos.z() - c.centerZ;
        double r = Math.hypot(dx, dz);
        double vx = vel.x(), vy = vel.y(), vz = vel.z();
        if (r >= c.radius - 1e-6 && r > 1e-6) {
            double nx = dx / r, nz = dz / r;
            double out = vx * nx + vz * nz;
            if (out > 0) { vx -= out * nx; vz -= out * nz; }
        }
        if (pos.y() >= c.topY - 1e-6 && vy > 0) vy = 0;
        if (pos.y() <= c.bottomY + 1e-6 && vy < 0) vy = 0;
        return new V3(vx, vy, vz);
    }

    /** Random waypoint well inside the arena. */
    public V3 waypoint(double u1, double u2, double u3) {
        double r = c.radius * 0.8 * Math.sqrt(u1);
        double a = u2 * Math.PI * 2;
        double span = c.topY - c.bottomY;
        double y = (c.bottomY + 0.25 * span) + u3 * (0.6 * span);
        return new V3(c.centerX + Math.cos(a) * r, y, c.centerZ + Math.sin(a) * r);
    }
}
