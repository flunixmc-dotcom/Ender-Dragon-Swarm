package com.dragonswarm;

/** Global rationing of heavy features so cost stays flat as dragon count grows. */
public final class DragonBudget {
    private int blocksLeft;
    private int growlsLeft;

    public void beginTick(SwarmConfig c, long now) {
        blocksLeft = c.maxBlocksPerTick;
        if (now % 20 == 0) growlsLeft = c.maxGrowlsPerSecond;
    }

    public int blocksLeft() { return blocksLeft; }
    public void useBlock() { blocksLeft--; }

    public boolean tryGrowl() {
        if (growlsLeft <= 0) return false;
        growlsLeft--;
        return true;
    }
}
