package com.dragonswarm;

/** Tiny immutable vector used by all pure-Java swarm logic (no Minecraft types). */
public record V3(double x, double y, double z) {
    public static final V3 ZERO = new V3(0, 0, 0);

    public V3 add(V3 o) { return new V3(x + o.x, y + o.y, z + o.z); }
    public V3 sub(V3 o) { return new V3(x - o.x, y - o.y, z - o.z); }
    public V3 mul(double s) { return new V3(x * s, y * s, z * s); }
    public double dot(V3 o) { return x * o.x + y * o.y + z * o.z; }
    public double lenSq() { return x * x + y * y + z * z; }
    public double len() { return Math.sqrt(lenSq()); }
    public double distSq(V3 o) { return sub(o).lenSq(); }
    public V3 norm() {
        double l = len();
        return l < 1e-9 ? ZERO : mul(1.0 / l);
    }

    /** Rotates {@code cur} toward {@code tgt} by at most maxAng radians. Returns a unit vector. */
    public static V3 turnToward(V3 cur, V3 tgt, double maxAng) {
        V3 a = cur.norm();
        V3 b = tgt.norm();
        if (b.lenSq() < 1e-12) return a;
        if (a.lenSq() < 1e-12) return b;
        double dot = Math.max(-1, Math.min(1, a.dot(b)));
        double ang = Math.acos(dot);
        if (ang <= maxAng) return b;
        if (ang > Math.PI - 1e-4) {
            // Exactly opposite: pick any perpendicular axis so the turn is well defined.
            b = new V3(-a.z(), 0, a.x()).norm();
            if (b.lenSq() < 1e-12) b = new V3(1, 0, 0);
            ang = Math.PI / 2;
        }
        double t = maxAng / ang;
        return a.mul(1 - t).add(b.mul(t)).norm();
    }
}
