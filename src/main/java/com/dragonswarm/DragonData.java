package com.dragonswarm;

import net.minecraft.world.entity.boss.enderdragon.EnderDragon;

/** Per-dragon runtime state. Persistent parts are mirrored into entity tags (see SwarmManager). */
public final class DragonData {
    public enum Mode { FOLLOW, SHUFFLE }

    public EnderDragon entity;
    public final long id;
    public final int index;           // stable small int used for time-slice staggering

    public int groupId = -1;
    public int slotIndex;
    public long nextShuffleTick;
    public boolean isBreaker;
    public Mode mode = Mode.FOLLOW;
    public int shuffleTarget = -1;
    public long shuffleEnd;

    public V3 pos, vel;
    public double speed;
    public V3 aim = V3.ZERO, aimTarget = V3.ZERO;
    public long aimEpoch = -1;

    public long nextBreakTick, nextBreathTick, nextGrowlTick, firingUntil;
    public double orbitPhase, orbitRate;

    public boolean dying;
    public long deathStart;
    public int deathLen;

    public DragonData(EnderDragon e, int index, long id) {
        this.entity = e;
        this.index = index;
        this.id = id;
        this.pos = new V3(e.getX(), e.getY(), e.getZ());
        this.vel = V3.ZERO;
    }
}
