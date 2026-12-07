package com.dragonswarm;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** Uniform 3D hash grid (default cell 16 blocks) for neighbor lookups. */
public final class SpatialGrid {
    private final double cell;
    private final Map<Long, List<DragonData>> cells = new HashMap<>();

    public SpatialGrid(double cell) { this.cell = cell; }

    private static long key(int cx, int cy, int cz) {
        return ((long) (cx & 0x1FFFFF) << 42) | ((long) (cy & 0x1FFFFF) << 21) | (cz & 0x1FFFFF);
    }

    public void clear() {
        cells.clear();
    }

    public void add(DragonData d) {
        V3 p = d.pos;
        long k = key((int) Math.floor(p.x() / cell), (int) Math.floor(p.y() / cell), (int) Math.floor(p.z() / cell));
        cells.computeIfAbsent(k, x -> new ArrayList<>(4)).add(d);
    }

    /** Calls fn for every other dragon within radius (radius should be <= cell size). */
    public void forEachNear(DragonData self, double radius, Consumer<DragonData> fn) {
        V3 p = self.pos;
        int cx = (int) Math.floor(p.x() / cell), cy = (int) Math.floor(p.y() / cell), cz = (int) Math.floor(p.z() / cell);
        double r2 = radius * radius;
        for (int x = cx - 1; x <= cx + 1; x++)
            for (int y = cy - 1; y <= cy + 1; y++)
                for (int z = cz - 1; z <= cz + 1; z++) {
                    List<DragonData> l = cells.get(key(x, y, z));
                    if (l == null) continue;
                    for (int i = 0; i < l.size(); i++) {
                        DragonData o = l.get(i);
                        if (o != self && o.pos.distSq(p) <= r2) fn.accept(o);
                    }
                }
    }
}
