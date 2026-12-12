package com.dragonswarm;

/** All tunables. Public mutable fields so Gson can persist them directly. */
public final class SwarmConfig {
    // Bounds (section 8)
    public double centerX = 0, centerZ = 0, radius = 300, topY = 500, bottomY = -40, softPushStart = 0.9;

    // Groups
    public int groupSize = 10;
    public int groupOffset = 1;          // 0 = single swarm, no exchange; multiplier on shuffle pool
    public int distanceOffset = 30;
    public double spreadMin = 0.7, spreadMax = 1.3;
    public double minSpacing = 12;
    public double awarenessRadius = 12;
    public double aimErrorRadius = 18;   // /range offset

    // Chase
    public double chaseProbability = 0.4;
    public double chaseMinY = -30, chaseMaxY = 80;   // no chase while every player is inside this Y band
    public int chaseMinSec = 15, chaseMaxSec = 40;

    // Shuffle
    public int poolMin = 2, poolMax = 4;
    public int transitMinSec = 8, transitMaxSec = 25;
    public int cooldownMinSec = 300, cooldownMaxSec = 900;

    // Epoch
    public int epochMinSec = 5, epochMaxSec = 20;

    // Time slicing
    public int aiStepTicks = 3, aiStepTicksFar = 6;
    public double farDistance = 128;

    // Movement
    public double baseSpeed = 1.0;        // blocks per tick
    public double maxTurnDegPerTick = 3.0;

    // Budgets
    public double breakerFraction = 0.07;
    public int maxBlocksPerTick = 20;
    public int breakerCooldownMinSec = 4, breakerCooldownMaxSec = 10;
    public int maxBreathClouds = 15;
    public int breathCloudSeconds = 6;
    public int maxFiringDragons = 4;
    public int breathCooldownMinSec = 12, breathCooldownMaxSec = 35;
    public int growlCooldownMinSec = 8, growlCooldownMaxSec = 25;
    public int maxGrowlsPerSecond = 3;
    public double growlRange = 96;

    // Caps / death / xp
    public int totalDragonCap = Integer.MAX_VALUE;
    public int deathTicksMin = 200, deathTicksMax = 200;   // vanilla dragon death length
    public boolean portalDependent = true;               // open the exit portal when the last dragon dies
    public int xpPerDragon = 500;
    public double crystalHealPerSecond = 2.0;
    public double weaponDamageMultiplier = 1.0;   // player damage to swarm dragons
    public double blockBreakChance = 0.015;       // chance per touched block
    public double hunterAboveY = 100;             // above this Y, a hunter squad is sent after the player
    public int hunterCount = 40;                  // dragons in the squad
    public double hunterSpeed = 1.5;              // squad anchor speed (blocks/tick)
    public double hunterBoost = 1.6;              // squad dragons may fly this much faster than normal
    public double crystalHealRange = 32;          // vanilla: only dragons near a crystal heal
    public boolean removeVanillaDragon = true;    // fallback if the fight blocker is not detected
}
