package com.dragonswarm;

import java.util.ArrayList;
import java.util.List;

/** A plain Java group anchor (not an entity). Dragons follow slots around it. */
public final class SwarmParent {
    public enum Mode { ROAM, CHASE }
    public enum Formation { LINE, V, CLUSTER }

    public final int id;
    public V3 pos = V3.ZERO, vel = new V3(0, 0, 1), waypoint;
    public Mode mode = Mode.ROAM;
    public long chaseEnd;
    public double spread = 1.0;
    public double tighten = 1.0;      // eases toward 0.7 while chasing
    public Formation formation = Formation.CLUSTER;
    public double speed = 0.6;
    public double minSpacing = 12;
    public long waypointEpoch = -1;
    public double cruiseY = 200;
    public long nextWaypointTick;
    public int wpCount;
    public boolean hunting;
    public java.util.UUID huntTarget;
    public int pending;               // dragons queued to spawn into this group
    public final List<DragonData> members = new ArrayList<>();

    public SwarmParent(int id) { this.id = id; }

    public int total() { return members.size() + pending; }

    private V3 heading() {
        V3 h = new V3(vel.x(), 0, vel.z()).norm();
        return h.lenSq() < 1e-9 ? new V3(0, 0, 1) : h;
    }

    /** World position of slot i out of n, plus the formation offset scaled by spread. */
    public V3 slot(int i, int n, int distanceOffset, long seed) {
        double R = distanceOffset * spread * tighten;
        V3 f = heading();
        V3 r = new V3(-f.z(), 0, f.x());
        double spacing = Math.max(minSpacing * tighten, n > 1 ? 2 * R / (n - 1) : R);
        V3 off;
        switch (formation) {
            case LINE -> off = r.mul((i - (n - 1) / 2.0) * spacing);
            case V -> {
                int k = (i + 1) / 2;
                double side = (i % 2 == 0) ? -1 : 1;
                off = r.mul(side * k * spacing).add(f.mul(-k * spacing * 0.8));
            }
            default -> {
                long h = SwarmRandom.hash(seed, id * 131L + i, 0, SwarmRandom.P_CLUSTER);
                V3 b = SwarmRandom.ball(h, Math.max(R, minSpacing * tighten * 1.5));
                off = new V3(b.x(), b.y() * 0.5, b.z());
            }
        }
        return pos.add(off);
    }
}
