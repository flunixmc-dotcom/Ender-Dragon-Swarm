package com.dragonswarm;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Persistent world data as a JSON file in the world folder (avoids depending on the
 * SavedData API, which has changed between recent versions).
 */
public final class SwarmState {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public SwarmConfig cfg = new SwarmConfig();
    public long seed;
    public boolean seedInitialized;
    public long epoch;
    public long nextEpochTick;
    public boolean frozen;
    public int totalSpawned;
    public int kills;
    public boolean portalOpen;
    public int cfgVersion;
    public boolean fightActive;
    public int portalY;
    public boolean portalYKnown;

    private static Path file(MinecraftServer s) {
        return s.getWorldPath(LevelResource.ROOT).resolve("dragonswarm.json");
    }

    public static SwarmState load(MinecraftServer s) {
        Path f = file(s);
        SwarmState st = null;
        try {
            if (Files.exists(f)) st = GSON.fromJson(Files.readString(f), SwarmState.class);
        } catch (Exception e) {
            SwarmMod.LOG.error("Could not read swarm state, using defaults", e);
        }
        if (st == null) st = new SwarmState();
        if (st.cfgVersion < 2) { st.cfg = new SwarmConfig(); st.cfgVersion = 2; }   // pick up new defaults
        if (st.cfgVersion < 3) { st.cfg.chaseMinY = -30; st.cfg.chaseMaxY = 80; st.cfgVersion = 3; }
        if (st.cfgVersion < 4) { st.cfg.deathTicksMin = 200; st.cfg.deathTicksMax = 200; st.cfgVersion = 4; }
        if (st.cfgVersion < 5) { st.cfg.totalDragonCap = Integer.MAX_VALUE; st.cfgVersion = 5; }
        if (st.cfgVersion < 6) { st.cfg.weaponDamageMultiplier = 1.0; st.cfgVersion = 6; }
        if (st.cfg == null) st.cfg = new SwarmConfig();
        if (!st.seedInitialized) {
            st.seed = SwarmRandom.mix(System.nanoTime() ^ System.currentTimeMillis());
            st.seedInitialized = true;
        }
        return st;
    }

    public void save(MinecraftServer s) {
        try {
            Files.writeString(file(s), GSON.toJson(this));
        } catch (IOException e) {
            SwarmMod.LOG.error("Could not save swarm state", e);
        }
    }
}
