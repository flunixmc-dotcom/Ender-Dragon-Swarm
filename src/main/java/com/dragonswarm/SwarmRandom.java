package com.dragonswarm;

import java.util.UUID;

/**
 * Stateless seeded hashing (SplitMix64). Every random choice is
 * hash(masterSeed, entityId, epoch, purpose). No shared RNG object exists.
 */
public final class SwarmRandom {
    private SwarmRandom() {}

    // Purposes: one constant per kind of decision so draws never correlate.
    public static final int P_EPOCH = 1, P_SPREAD = 2, P_FORM = 3, P_PSPEED = 4, P_WAYPOINT = 5,
            P_CHASE = 6, P_CHASEPICK = 7, P_CHASEDUR = 8, P_AIM = 9, P_STAGGER = 10, P_COOLDOWN = 11,
            P_TRANSIT = 12, P_TARGETMODE = 13, P_TARGETPICK = 14, P_BREAKER = 15, P_BREAKCD = 16,
            P_BREATH = 17, P_GROWL = 18, P_DEATH = 19, P_XPORBS = 20, P_CLUSTER = 21, P_JITTER = 22,
            P_DSPEED = 23, P_YAW = 24, P_HEADING = 25;

    public static long mix(long z) {
        z += 0x9E3779B97F4A7C15L;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    public static long hash(long seed, long id, long epoch, int purpose) {
        long h = mix(seed);
        h = mix(h ^ id);
        h = mix(h ^ (epoch * 0x632BE59BD9B4E019L));
        h = mix(h ^ purpose);
        return h;
    }

    public static long idOf(UUID u) {
        return mix(u.getMostSignificantBits() ^ Long.rotateLeft(u.getLeastSignificantBits(), 29));
    }

    /** [0,1) */
    public static double unit(long h) { return (h >>> 11) * 0x1.0p-53; }

    public static double unit(long seed, long id, long epoch, int purpose) {
        return unit(hash(seed, id, epoch, purpose));
    }

    public static double range(long seed, long id, long epoch, int purpose, double lo, double hi) {
        return lo + (hi - lo) * unit(seed, id, epoch, purpose);
    }

    /** Inclusive integer range from an existing hash. */
    public static int rangeInt(long h, int lo, int hi) {
        if (hi <= lo) return lo;
        return lo + (int) Math.floorMod(h, (long) (hi - lo + 1));
    }

    /** Uniform point inside a ball of the given radius, derived from one hash. */
    public static V3 ball(long h, double radius) {
        long h2 = mix(h), h3 = mix(h2);
        double theta = unit(h) * Math.PI * 2;
        double z = unit(h2) * 2 - 1;
        double rho = Math.sqrt(1 - z * z);
        double r = radius * Math.cbrt(unit(h3));
        return new V3(rho * Math.cos(theta) * r, z * r, rho * Math.sin(theta) * r);
    }
}
