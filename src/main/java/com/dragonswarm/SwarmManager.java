package com.dragonswarm;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.AreaEffectCloud;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.enderdragon.EnderDragonPart;
import net.minecraft.world.entity.projectile.hurtingprojectile.DragonFireball;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.*;

import static com.dragonswarm.SwarmRandom.*;

/**
 * Owns all groups, the tick loop, seed/epoch and global counts.
 * One instance per server; it only ever touches the End dimension.
 */
public final class SwarmManager {
    public static final String TAG_SWARM = "swarm_dragon";
    public static final String TAG_GROUP = "swarm_g";
    public static final String TAG_NEXT = "swarm_ns";
    public static final String TAG_BREAKER = "swarm_breaker";
    public static final String TAG_CLOUD = "swarm_cloud";
    public static final String TAG_STATIC = "swarm_static";

    private static final Set<Block> NEVER_BREAK = Set.of(Blocks.OBSIDIAN, Blocks.BEDROCK, Blocks.END_STONE,
            Blocks.END_PORTAL, Blocks.END_PORTAL_FRAME, Blocks.END_GATEWAY, Blocks.BARRIER);

    private record PendingSpawn(V3 pos, int group, boolean crammed) {}

    private final MinecraftServer server;
    public final SwarmState state;
    public final SwarmConfig cfg;
    private final SwarmBounds bounds;
    private final Map<UUID, DragonData> dragons = new HashMap<>();
    private final List<DragonData> list = new ArrayList<>();
    private final Map<Integer, SwarmParent> parents = new LinkedHashMap<>();
    private final SpatialGrid grid = new SpatialGrid(16);
    private final DragonBudget budget = new DragonBudget();
    private final SwarmBossBar bar = new SwarmBossBar();
    private final ArrayDeque<PendingSpawn> pending = new ArrayDeque<>();
    private int nextGroupId = 0, nextIndex = 0;
    private long epochStart = 0;
    private boolean started = false;
    private final Map<UUID, V3> lastPlayerPos = new HashMap<>();
    private final Map<UUID, V3> playerVel = new HashMap<>();

    public SwarmManager(MinecraftServer server) {
        this.server = server;
        this.state = SwarmState.load(server);
        this.cfg = state.cfg;
        this.bounds = new SwarmBounds(cfg);
    }

    public void save() { state.save(server); }
    public void shutdown() { bar.clear(); }
    public int alive() {
        int n = pending.size();
        for (DragonData d : list) if (!d.dying && !d.entity.isRemoved()) n++;
        return n;
    }

    public void onJoin(ServerPlayer p) {
        p.sendSystemMessage(Component.literal("[Dragon Swarm] seed: " + state.seed + " (set with /globalrandom <int>)"));
    }

    // =====================================================================================
    // Command-facing API
    // =====================================================================================

    public int enqueueSpawn(ServerLevel level, V3 at, boolean crammed, long layoutSeed, int count) {
        if (alive() == 0) state.totalSpawned = 0;   // fresh fight
        state.fightActive = true;                   // /enderdragon spawn starts the fight
        int room = cfg.totalDragonCap - alive();
        count = Math.max(0, Math.min(count, room));
        if (count == 0) return 0;

        List<V3> pts = triangle(count, at, crammed, layoutSeed);
        int size = Math.max(3, cfg.groupSize);
        int full = count / size;
        int rem = count - full * size;
        int groups = full + (rem >= 3 || full == 0 ? 1 : 0);
        SwarmParent[] ps = new SwarmParent[groups];
        for (int g = 0; g < groups; g++) {
            ps[g] = createParent(nextGroupId++, V3.ZERO);
            ps[g].minSpacing = crammed ? 4 : cfg.minSpacing;
        }
        double[] sx = new double[groups], sy = new double[groups], sz = new double[groups];
        int[] cnt = new int[groups];
        for (int i = 0; i < count; i++) {
            int g = Math.min(i / size, groups - 1);
            pending.add(new PendingSpawn(pts.get(i), ps[g].id, crammed));
            ps[g].pending++;
            sx[g] += pts.get(i).x(); sy[g] += pts.get(i).y(); sz[g] += pts.get(i).z(); cnt[g]++;
        }
        for (int g = 0; g < groups; g++) {
            ps[g].pos = new V3(sx[g] / cnt[g], sy[g] / cnt[g], sz[g] / cnt[g]);
            parents.put(ps[g].id, ps[g]);
        }
        state.totalSpawned += count;
        return count;
    }

    public int despawn(Integer count) {
        int removed = 0;
        boolean all = count == null;
        int want = all ? Integer.MAX_VALUE : count;
        // Queued spawns first (they have no entity yet).
        while (removed < want && !pending.isEmpty()) {
            PendingSpawn ps = pending.pollLast();
            SwarmParent p = parents.get(ps.group());
            if (p != null) p.pending--;
            removed++;
        }
        for (int i = list.size() - 1; i >= 0 && removed < want; i--) {
            DragonData d = list.get(i);
            removeFromGroup(d);
            d.entity.discard();           // silent: no XP, no kills, no portal progress
            dragons.remove(d.entity.getUUID());
            list.remove(i);
            removed++;
        }
        state.totalSpawned = all ? 0 : Math.max(0, state.totalSpawned - removed);
        if (alive() == 0) state.fightActive = false;   // despawned, not defeated: nothing opens
        return removed;
    }

    public void setFrozen(boolean f) { state.frozen = f; }

    public void setSeed(long s) {
        state.seed = s;
        state.epoch = 0;
        ServerLevel end = server.getLevel(Level.END);
        long now = end != null ? end.getGameTime() : 0;
        epochStart = now;
        scheduleEpoch(now);
    }

    public void forceOpenPortal() {
        ServerLevel end = server.getLevel(Level.END);
        if (end != null) { state.portalOpen = false; openPortal(end); }
    }

    public int groupCount() { return parents.size(); }
    public int pendingCount() { return pending.size(); }

    // =====================================================================================
    // Spawn layout
    // =====================================================================================

    private List<V3> triangle(int count, V3 at, boolean crammed, long layoutSeed) {
        int rows = 0;
        while ((long) rows * (rows + 1) / 2 < count) rows++;
        double s = crammed ? 6 : 16;
        List<double[]> local = new ArrayList<>();
        outer:
        for (int r = 0; r < rows; r++) {
            int n = rows - r;
            for (int k = 0; k < n; k++) {
                if (local.size() >= count) break outer;
                local.add(new double[]{(k - (n - 1) / 2.0) * s, r * s});
            }
        }
        double height = (rows - 1) * s;
        double ox = at != null ? at.x() : cfg.centerX;
        double oy = at != null ? at.y() : 200;
        double oz = at != null ? at.z() : cfg.centerZ - height / 3.0;

        // Tighten so every dragon fits inside the cylinder.
        double maxD = 1;
        for (double[] p : local) maxD = Math.max(maxD, Math.hypot(ox + p[0] - cfg.centerX, oz + p[1] - cfg.centerZ));
        double f = Math.min(1.0, (cfg.radius * 0.95) / maxD);

        List<V3> out = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            double[] p = local.get(i);
            double jx = (unit(layoutSeed, i, 0, P_JITTER) - 0.5) * 4;
            double jz = (unit(layoutSeed, i, 1, P_JITTER) - 0.5) * 4;
            double jy = (unit(layoutSeed, i, 2, P_JITTER) - 0.5) * 4;
            double x = ox + (p[0] * f) + jx;
            double z = oz + (p[1] * f) + jz;
            // If f < 1 the offset from the origin shrinks; also pull origin-relative placement inward.
            out.add(bounds.clampPoint(new V3(x, oy + jy, z)));
        }
        return out;
    }

    // =====================================================================================
    // Main tick
    // =====================================================================================

    public void tick() {
        ServerLevel level = server.getLevel(Level.END);
        if (level == null) return;
        long now = level.getGameTime();
        if (!started) {
            started = true;
            epochStart = now;
            if (state.nextEpochTick <= 0) scheduleEpoch(now);
            adopt(level, now);
        }
        if (now % 40 == 0) adopt(level, now);

        List<ServerPlayer> players = level.players();
        for (ServerPlayer pl : players) {
            V3 cur = new V3(pl.getX(), pl.getY(), pl.getZ());
            V3 prev = lastPlayerPos.put(pl.getUUID(), cur);
            if (prev != null) playerVel.put(pl.getUUID(), cur.sub(prev));
        }

        if (now >= state.nextEpochTick) {
            state.epoch++;
            epochStart = now;
            scheduleEpoch(now);
            onEpoch(now, players);
        }

        processSpawns(level, now);
        if (!state.frozen && now % 10 == 0) updateHunters(now, players);
        if (!state.frozen && now % 2 == 0) updateParents(now, players);
        if (now % 3 == 0) rebuildGrid();
        budget.beginTick(cfg, now);

        int firing = 0;
        for (DragonData d : list) if (d.firingUntil > now) firing++;

        List<DragonData> finished = null;
        for (int i = 0; i < list.size(); i++) {
            DragonData d = list.get(i);
            if (d.entity.isRemoved()) {
                if (finished == null) finished = new ArrayList<>();
                finished.add(d);
                continue;
            }
            if (d.dying) {
                if (tickDeath(level, d, now, players)) {
                    if (finished == null) finished = new ArrayList<>();
                    finished.add(d);
                }
                continue;
            }
            if (d.entity.isDeadOrDying() || d.entity.getHealth() <= 1.0f) { startDeath(d, now); continue; }
            if (state.frozen) continue;

            ServerPlayer near = nearestPlayer(players, d.pos);
            double nd2 = near == null ? Double.MAX_VALUE : distSq(near, d.pos);
            boolean far = nd2 > cfg.farDistance * cfg.farDistance;
            int step = far ? cfg.aiStepTicksFar : cfg.aiStepTicks;
            if ((now + d.index) % step != 0) continue;

            aiStep(level, d, step, now);
            if (nd2 < 48 * 48) hitNearby(level, d);
            if (now >= d.nextBreakTick && budget.blocksLeft() > 0 && nd2 < 160 * 160) {
                d.nextBreakTick = now + 20L * rangeInt(hash(state.seed, d.id, now, P_BREAKCD),
                        cfg.breakerCooldownMinSec, cfg.breakerCooldownMaxSec);
                breakBlocks(level, d);
            }
            if (near != null && now >= d.nextBreathTick) {
                d.nextBreathTick = now + 20L * rangeInt(hash(state.seed, d.id, now, P_BREATH),
                        cfg.breathCooldownMinSec, cfg.breathCooldownMaxSec);
                double dist = Math.sqrt(nd2);
                if (firing < cfg.maxFiringDragons && dist > 10 && dist < 130) {
                    fireAt(level, d, near, now);
                    firing++;
                }
            }
            if (now >= d.nextGrowlTick) {
                d.nextGrowlTick = now + 20L * rangeInt(hash(state.seed, d.id, now, P_GROWL),
                        cfg.growlCooldownMinSec, cfg.growlCooldownMaxSec);
                if (near != null && nd2 <= cfg.growlRange * cfg.growlRange && budget.tryGrowl()) {
                    level.playSound(null, d.pos.x(), d.pos.y(), d.pos.z(), SoundEvents.ENDER_DRAGON_GROWL,
                            SoundSource.HOSTILE, 4.0f, 0.8f + (float) unit(hash(state.seed, d.id, now, P_GROWL + 100)) * 0.4f);
                }
            }
        }
        if (finished != null) {
            for (DragonData d : finished) {
                removeFromGroup(d);
                dragons.remove(d.entity.getUUID());
                list.remove(d);
            }
        }

        if (now % 20 == 0) {
            if (!state.frozen) { mergeSmallGroups(); shufflePool(now); }
            healFromCrystals(level);
            removeVanillaDragons(level);
        }
        if (now % 10 == 0) bar.update(server, level, alive(), state.fightActive ? state.totalSpawned : 0);
        if (now % 5 == 0) limitClouds(level);
        if (now % 1200 == 0) save();
    }

    private void scheduleEpoch(long now) {
        state.nextEpochTick = now + 20L * rangeInt(hash(state.seed, 0, state.epoch, P_EPOCH), cfg.epochMinSec, cfg.epochMaxSec);
    }

    private long epochLen() { return Math.max(1, state.nextEpochTick - epochStart); }

    private long stagger(long id) { return Math.floorMod(hash(state.seed, id, state.epoch, P_STAGGER), epochLen()); }

    // =====================================================================================
    // Chase / parents
    // =====================================================================================

    private void onEpoch(long now, List<ServerPlayer> players) {
        if (players.isEmpty() || parents.isEmpty()) return;
        boolean outside = false;
        for (ServerPlayer pl : players) {
            if (!pl.isSpectator() && (pl.getY() > cfg.chaseMaxY || pl.getY() < cfg.chaseMinY)) { outside = true; break; }
        }
        if (!outside) return;
        if (unit(state.seed, 0, state.epoch, P_CHASE) >= cfg.chaseProbability) return;
        List<SwarmParent> roam = new ArrayList<>();
        for (SwarmParent p : parents.values()) if (p.mode == SwarmParent.Mode.ROAM && !p.members.isEmpty()) roam.add(p);
        if (roam.isEmpty()) return;
        SwarmParent p = roam.get((int) Math.floorMod(hash(state.seed, 1, state.epoch, P_CHASEPICK), (long) roam.size()));
        p.mode = SwarmParent.Mode.CHASE;
        p.chaseEnd = now + 20L * rangeInt(hash(state.seed, p.id, state.epoch, P_CHASEDUR), cfg.chaseMinSec, cfg.chaseMaxSec);
    }

    private SwarmParent createParent(int id, V3 pos) {
        SwarmParent p = new SwarmParent(id);
        p.pos = pos;
        p.spread = cfg.spreadMin + (cfg.spreadMax - cfg.spreadMin) * unit(state.seed, id, 0, P_SPREAD);
        p.formation = SwarmParent.Formation.CLUSTER;   // loose flock, no rigid lines
        p.speed = 0.45 + 0.30 * unit(state.seed, id, 0, P_PSPEED);
        p.cruiseY = cfg.bottomY + (cfg.topY - cfg.bottomY) * (0.2 + 0.55 * unit(state.seed, id, 0, 42));
        double a = unit(state.seed, id, 0, P_HEADING) * Math.PI * 2;
        p.vel = new V3(Math.cos(a), 0, Math.sin(a)).mul(p.speed);
        p.minSpacing = cfg.minSpacing;
        nextGroupId = Math.max(nextGroupId, id + 1);
        return p;
    }

    private void pickWaypoint(SwarmParent p, long now) {
        p.wpCount++;
        long h = hash(state.seed, p.id, p.wpCount, P_WAYPOINT);
        long h2 = mix(h), h3 = mix(h2), h4 = mix(h3);
        double span = cfg.topY - cfg.bottomY;
        if (unit(h4) < 0.35) p.cruiseY = cfg.bottomY + span * (0.2 + 0.55 * unit(mix(h4)));
        V3 w = bounds.waypoint(unit(h), unit(h2), 0.5);
        double y = p.cruiseY + (unit(h3) - 0.5) * 120;
        y = Math.max(y, groundY(w.x(), w.z()) + 30);
        p.waypoint = bounds.clampPoint(new V3(w.x(), y, w.z()));
        p.nextWaypointTick = now + 20L * rangeInt(mix(h4), 15, 45);
        p.waypointEpoch = state.epoch;
    }

    private void updateParents(long now, List<ServerPlayer> players) {
        for (SwarmParent p : parents.values()) {
            boolean chase = p.mode == SwarmParent.Mode.CHASE;
            if (chase && now >= p.chaseEnd) { p.mode = SwarmParent.Mode.ROAM; chase = false; p.hunting = false; p.huntTarget = null; }
            p.tighten += ((chase ? 0.7 : 1.0) - p.tighten) * 0.05;
            if (chase) {
                ServerPlayer pl = p.hunting ? playerById(players, p.huntTarget) : nearestPlayer(players, p.pos);
                if (pl != null) p.waypoint = bounds.clampPoint(new V3(pl.getX(), pl.getY() + 4, pl.getZ()));
                else { p.mode = SwarmParent.Mode.ROAM; chase = false; }
            }
            if (!chase) {
                boolean close = p.waypoint == null || p.waypoint.sub(p.pos).len() < 40;
                if (close || now >= p.nextWaypointTick) pickWaypoint(p, now);
            }
            V3 desired = p.waypoint.sub(p.pos);
            double speed = chase ? (p.hunting ? cfg.hunterSpeed : Math.min(p.speed * 1.3, 0.85)) : p.speed;
            V3 dir = capPitch(V3.turnToward(p.vel, desired, Math.toRadians(p.hunting ? 4.0 : 1.5) * 2), p.hunting ? 0.9 : 0.55);
            p.vel = dir.mul(speed);
            p.pos = bounds.clampPoint(p.pos.add(p.vel.mul(2)));
            double minAnchorY = groundY(p.pos.x(), p.pos.z()) + 25;
            if (p.pos.y() < minAnchorY) p.pos = new V3(p.pos.x(), Math.min(minAnchorY, p.pos.y() + 1.0), p.pos.z());
        }
    }

    // =====================================================================================
    // Dragon steering
    // =====================================================================================

    private void rebuildGrid() {
        grid.clear();
        for (DragonData d : list) if (!d.dying) grid.add(d);
    }

    private void aiStep(ServerLevel level, DragonData d, int step, long now) {
        // Aim error: staggered re-roll, smoothed so it is never re-rolled each tick.
        if (d.aimEpoch != state.epoch && now >= epochStart + stagger(d.id)) {
            d.aimEpoch = state.epoch;
            d.aimTarget = ball(hash(state.seed, d.id, state.epoch, P_AIM), cfg.aimErrorRadius);
        }
        d.aim = d.aim.add(d.aimTarget.sub(d.aim).mul(Math.min(1.0, 0.02 * step)));

        boolean hunting = false;
        V3 want;
        if (d.mode == DragonData.Mode.SHUFFLE) {
            SwarmParent tp = parents.get(d.shuffleTarget);
            if (tp == null || now >= d.shuffleEnd) {
                SwarmParent n = nearestParent(d.pos, -1);
                if (n != null) joinGroup(d, n, now);
                else d.mode = DragonData.Mode.FOLLOW;
                return;
            }
            int n = tp.members.size() + 1;
            V3 target = tp.slot(n - 1, n, cfg.distanceOffset, state.seed).add(d.aim);
            V3 to = target.sub(d.pos);
            if (to.len() < 6) { joinGroup(d, tp, now); return; }
            want = to.norm().mul(d.speed * 0.9);
        } else {
            SwarmParent p = parents.get(d.groupId);
            if (p == null) {
                SwarmParent n = nearestParent(d.pos, -1);
                if (n == null) return;
                joinGroup(d, n, now);
                p = n;
            }
            V3 slotW = p.slot(d.slotIndex, Math.max(1, p.members.size()), cfg.distanceOffset, state.seed);
            V3 target = orbit(d, p, slotW, now).add(d.aim);
            V3 to = target.sub(d.pos);
            double dist = to.len();
            want = p.vel.add(to.norm().mul(Math.min(dist * 0.08, d.speed)));
            if (p.hunting && p.huntTarget != null) {   // squad dragons dive straight at the player, leading the target
                net.minecraft.world.entity.player.Player hp = level.getPlayerByUUID(p.huntTarget);
                if (hp != null) {
                    V3 pv = playerVel.getOrDefault(p.huntTarget, V3.ZERO);
                    V3 tgt = new V3(hp.getX() + pv.x() * 10, hp.getY() + 1 + pv.y() * 10, hp.getZ() + pv.z() * 10).add(d.aim.mul(0.3));
                    want = tgt.sub(d.pos).norm().mul(d.speed * cfg.hunterBoost);
                    hunting = true;
                }
            }
        }

        // Separation from neighbours inside the awareness radius.
        final double aw = Math.min(cfg.awarenessRadius, 16);
        final V3[] sep = {V3.ZERO};
        grid.forEachNear(d, aw, o -> {
            V3 delta = d.pos.sub(o.pos);
            double dd = delta.len();
            if (dd < 1e-3) delta = new V3(unit(hash(state.seed, d.id ^ o.id, 0, P_JITTER)) - 0.5, 0, 0.5);
            else delta = delta.mul(1.0 / dd).mul(1.0 - dd / aw);
            sep[0] = sep[0].add(delta);
        });

        V3 desired = want.add(sep[0].mul(1.2)).add(bounds.push(d.pos).mul(2.5)).add(terrainPush(level, d).mul(1.5));

        // Turn with a capped rate, then move at the dragon's speed.
        double maxAng = Math.toRadians(cfg.maxTurnDegPerTick * (hunting ? 2.0 : 1.0)) * step;
        double curSpeed = d.vel.len();
        double tgtSpeed = Math.max(0.35, Math.min(hunting ? d.speed * cfg.hunterBoost : d.speed, desired.len()));
        V3 dir = capPitch(curSpeed < 0.01 ? desired.norm() : V3.turnToward(d.vel, desired, maxAng), hunting ? 0.95 : 0.6);
        double sp = curSpeed < 0.01 ? tgtSpeed : curSpeed + Math.max(-0.05 * step, Math.min(0.05 * step, tgtSpeed - curSpeed));
        d.vel = dir.mul(sp);

        V3 np = d.pos.add(d.vel.mul(step));
        if (pathBlocked(level, d.pos, np, d.vel)) {   // never move into a solid block: climb instead
            np = d.pos.add(new V3(0, (blockedAt(level, d.pos, d.vel) ? 1.2 : 0.6) * step, 0));
            d.vel = new V3(d.vel.x() * 0.3, 0.6, d.vel.z() * 0.3);
        }
        if (!bounds.inside(np)) {                // hard safety clamp, should rarely run
            np = bounds.clampPoint(np);
            d.vel = bounds.cancelOutward(np, d.vel);
        }
        d.pos = np;
        applyToEntity(d, step <= cfg.aiStepTicks);
    }

    private void applyToEntity(DragonData d, boolean withParts) {
        EnderDragon e = d.entity;
        e.setPos(d.pos.x(), d.pos.y(), d.pos.z());
        e.setDeltaMovement(d.vel.x(), d.vel.y(), d.vel.z());
        double hx = d.vel.x(), hz = d.vel.z();
        double hl = Math.hypot(hx, hz);
        if (hl > 1e-4) {
            // Vanilla dragons use yaw = 180 - atan2(dx, dz): the model faces backwards relative to travel.
            float yaw = (float) (180.0 - Math.toDegrees(Math.atan2(hx, hz)));
            e.setYRot(yaw);
            e.yBodyRot = yaw;
            e.yHeadRot = yaw;
            if (withParts) positionParts(e, hx / hl, hz / hl);
        }
    }

    // Offsets (forward, up, side) for vanilla sub-entity order:
    // head, neck, body, tail1, tail2, tail3, wing1, wing2.
    // APPROXIMATE: verify with F3+B and tune against a vanilla dragon.
    private static final double[][] PART_OFFSETS = {
            {6.5, 1.0, 0}, {5.0, 1.0, 0}, {0.5, 0, 0},
            {-5.5, 0, 0}, {-8.0, 0, 0}, {-10.5, 0, 0},
            {0.0, 2.0, 4.5}, {0.0, 2.0, -4.5}
    };

    private void positionParts(EnderDragon e, double fx, double fz) {
        EnderDragonPart[] parts = e.getSubEntities();
        double rx = -fz, rz = fx;
        for (int i = 0; i < parts.length && i < PART_OFFSETS.length; i++) {
            double[] o = PART_OFFSETS[i];
            parts[i].setPos(e.getX() + fx * o[0] + rx * o[2], e.getY() + o[1], e.getZ() + fz * o[0] + rz * o[2]);
        }
    }

    /** Contact damage (vanilla aiStep did this; we cancel aiStep for swarm dragons). */
    private void hitNearby(ServerLevel level, DragonData d) {
        EnderDragonPart[] parts = d.entity.getSubEntities();
        if (parts.length == 0) return;
        AABB box = parts[0].getBoundingBox().inflate(1.5);
        for (LivingEntity le : level.getEntitiesOfClass(LivingEntity.class, box, x -> !(x instanceof EnderDragon))) {
            le.hurtServer(level, level.damageSources().mobAttack(d.entity), 10.0f);
            le.push(d.vel.x() * 0.8, 0.4, d.vel.z() * 0.8);
        }
    }

    // =====================================================================================
    // Groups, merging, shuffling
    // =====================================================================================

    private void reslot(SwarmParent p) {
        for (int i = 0; i < p.members.size(); i++) p.members.get(i).slotIndex = i;
    }

    private void removeFromGroup(DragonData d) {
        SwarmParent p = parents.get(d.groupId);
        if (p != null) { p.members.remove(d); reslot(p); }
    }

    private void joinGroup(DragonData d, SwarmParent p, long now) {
        d.mode = DragonData.Mode.FOLLOW;
        d.groupId = p.id;
        p.members.add(d);
        d.slotIndex = p.members.size() - 1;
        d.nextShuffleTick = now + 20L * rangeInt(hash(state.seed, d.id, state.epoch, P_COOLDOWN),
                cfg.cooldownMinSec, cfg.cooldownMaxSec);
        retag(d);
    }

    private SwarmParent nearestParent(V3 pos, int excludeId) {
        SwarmParent best = null;
        double bd = Double.MAX_VALUE;
        for (SwarmParent p : parents.values()) {
            if (p.id == excludeId) continue;
            double dd = p.pos.distSq(pos);
            if (dd < bd) { bd = dd; best = p; }
        }
        return best;
    }

    private void mergeSmallGroups() {
        if (parents.size() < 2) return;
        for (SwarmParent p : new ArrayList<>(parents.values())) {
            if (p.pending > 0) continue;
            if (p.members.isEmpty()) { parents.remove(p.id); continue; }
            if (p.members.size() >= 3) continue;
            SwarmParent t = nearestParent(p.pos, p.id);
            if (t == null) continue;
            for (DragonData d : new ArrayList<>(p.members)) {
                d.groupId = t.id;
                t.members.add(d);
                d.slotIndex = t.members.size() - 1;
                retag(d);
            }
            p.members.clear();
            parents.remove(p.id);
        }
    }

    private void shufflePool(long now) {
        if (cfg.groupOffset <= 0 || parents.size() < 2) return;
        int minP = Math.max(1, cfg.poolMin * cfg.groupOffset);
        int maxP = Math.max(minP, cfg.poolMax * cfg.groupOffset);
        int inTransit = 0;
        for (DragonData d : list) if (d.mode == DragonData.Mode.SHUFFLE && !d.dying) inTransit++;
        int guard = 0;
        while (inTransit < maxP && guard++ < 8) {
            // Smallest nextShuffleTick = longest-waiting eligible dragon, or the soonest-to-expire
            // one when nobody is eligible, so the pool never drops below the minimum.
            DragonData best = null;
            for (DragonData d : list) {
                if (d.dying || d.mode != DragonData.Mode.FOLLOW) continue;
                SwarmParent src = parents.get(d.groupId);
                if (src == null || src.members.size() <= 3) continue;   // keep sources >= 3
                if (best == null || d.nextShuffleTick < best.nextShuffleTick) best = d;
            }
            if (best == null) break;
            boolean eligible = best.nextShuffleTick <= now;
            if (!eligible && inTransit >= minP) break;
            SwarmParent target = pickTarget(best);
            if (target == null) break;
            startShuffle(best, target, now);
            inTransit++;
        }
    }

    private SwarmParent pickTarget(DragonData d) {
        List<SwarmParent> c = new ArrayList<>();
        for (SwarmParent p : parents.values()) if (p.id != d.groupId && p.members.size() >= 3) c.add(p);
        if (c.isEmpty()) return null;
        c.sort(Comparator.comparingDouble(p -> p.pos.distSq(d.pos)));
        long h = hash(state.seed, d.id, state.epoch, P_TARGETPICK);
        boolean near = unit(state.seed, d.id, state.epoch, P_TARGETMODE) < 0.5;
        int idx = near ? (int) Math.floorMod(h, (long) Math.min(3, c.size())) : (int) Math.floorMod(h, (long) c.size());
        return c.get(idx);
    }

    private void startShuffle(DragonData d, SwarmParent target, long now) {
        removeFromGroup(d);
        d.groupId = -1;
        d.mode = DragonData.Mode.SHUFFLE;
        d.shuffleTarget = target.id;
        d.shuffleEnd = now + 20L * rangeInt(hash(state.seed, d.id, state.epoch, P_TRANSIT),
                cfg.transitMinSec, cfg.transitMaxSec);
    }

    // =====================================================================================
    // Spawning / adopting / persistence via tags
    // =====================================================================================

    private void processSpawns(ServerLevel level, long now) {
        for (int i = 0; i < 25 && !pending.isEmpty(); i++) {
            PendingSpawn ps = pending.poll();
            SwarmParent p = parents.get(ps.group());
            if (p == null) { continue; }
            p.pending--;
            EnderDragon e = dragonType(level).create(level, EntitySpawnReason.COMMAND);
            if (e == null) continue;
            e.setPos(ps.pos().x(), ps.pos().y(), ps.pos().z());
            long id = idOf(e.getUUID());
            e.setYRot((float) (unit(state.seed, id, 0, P_YAW) * 360.0));
            boolean breaker = unit(state.seed, id, 0, P_BREAKER) < cfg.breakerFraction;
            e.addTag(TAG_SWARM);
            if (breaker) e.addTag(TAG_BREAKER);
            level.addFreshEntity(e);
            DragonData d = track(e, id, breaker);
            joinGroup(d, p, now);
        }
    }

    private DragonData track(EnderDragon e, long id, boolean breaker) {
        DragonData d = new DragonData(e, nextIndex++, id);
        d.isBreaker = breaker;
        d.speed = cfg.baseSpeed * (0.85 + 0.4 * unit(state.seed, id, 0, P_DSPEED));
        d.orbitPhase = unit(state.seed, id, 0, 40) * Math.PI * 2;
        d.orbitRate = (unit(state.seed, id, 0, 41) - 0.5) * 0.012;
        e.setSilent(true);   // stops 300 vanilla client-side growl/flap sounds; we play budgeted growls
        long now = e.level().getGameTime();
        d.nextBreakTick = now + 20L * rangeInt(hash(state.seed, id, 1, P_BREAKCD), 1, cfg.breakerCooldownMaxSec);
        d.nextBreathTick = now + 20L * rangeInt(hash(state.seed, id, 1, P_BREATH), 5, cfg.breathCooldownMaxSec);
        d.nextGrowlTick = now + 20L * rangeInt(hash(state.seed, id, 1, P_GROWL), 1, cfg.growlCooldownMaxSec);
        dragons.put(e.getUUID(), d);
        list.add(d);
        return d;
    }

    private void retag(DragonData d) {
        EnderDragon e = d.entity;
        for (String t : new ArrayList<>(e.entityTags())) {
            if (t.startsWith(TAG_GROUP) || t.startsWith(TAG_NEXT)) e.removeTag(t);
        }
        e.addTag(TAG_GROUP + d.groupId);
        e.addTag(TAG_NEXT + d.nextShuffleTick);
    }

    /** Rebuilds dragons and parents from entity tags (world load, chunk reload). */
    private void adopt(ServerLevel level, long now) {
        List<? extends EnderDragon> found = level.getEntities(EntityTypeTest.forClass(EnderDragon.class), SwarmMod::isSwarm);
        Set<Integer> fresh = new HashSet<>();
        for (EnderDragon e : found) {
            if (e.isRemoved()) continue;
            DragonData old = dragons.get(e.getUUID());
            if (old != null) { old.entity = e; continue; }
            int g = -1;
            long ns = now;
            boolean breaker = false;
            for (String t : e.entityTags()) {
                try {
                    if (t.startsWith(TAG_GROUP)) g = Integer.parseInt(t.substring(TAG_GROUP.length()));
                    else if (t.startsWith(TAG_NEXT)) ns = Long.parseLong(t.substring(TAG_NEXT.length()));
                    else if (t.equals(TAG_BREAKER)) breaker = true;
                } catch (NumberFormatException ignored) {}
            }
            DragonData d = track(e, idOf(e.getUUID()), breaker);
            d.nextShuffleTick = ns;
            if (e.isDeadOrDying()) { d.dying = true; d.deathStart = now; d.deathLen = 40; continue; }
            if (g < 0) g = nextGroupId++;
            SwarmParent p = parents.get(g);
            if (p == null) {
                p = createParent(g, d.pos);
                parents.put(g, p);
                fresh.add(g);
            }
            d.groupId = g;
            p.members.add(d);
            d.slotIndex = p.members.size() - 1;
            d.nextShuffleTick = ns;
        }
        for (int g : fresh) {
            SwarmParent p = parents.get(g);
            if (p == null || p.members.isEmpty()) continue;
            double x = 0, y = 0, z = 0;
            for (DragonData d : p.members) { x += d.pos.x(); y += d.pos.y(); z += d.pos.z(); }
            int n = p.members.size();
            p.pos = new V3(x / n, y / n, z / n);
        }
        // Drop parents that lost every dragon (and have nothing queued).
        parents.values().removeIf(p -> p.members.isEmpty() && p.pending == 0 && parents.size() > 0
                && dragons.values().stream().noneMatch(d -> d.shuffleTarget == p.id && d.mode == DragonData.Mode.SHUFFLE));
    }

    // =====================================================================================
    // Budgets: blocks, breath, clouds, crystals
    // =====================================================================================

    private void breakBlocks(ServerLevel level, DragonData d) {
        EnderDragonPart[] parts = d.entity.getSubEntities();
        if (parts.length == 0) return;
        AABB box = parts[0].getBoundingBox().inflate(2.5);
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int x = (int) Math.floor(box.minX); x <= Math.floor(box.maxX); x++)
            for (int y = (int) Math.floor(box.minY); y <= Math.floor(box.maxY); y++)
                for (int z = (int) Math.floor(box.minZ); z <= Math.floor(box.maxZ); z++) {
                    if (budget.blocksLeft() <= 0) return;
                    pos.set(x, y, z);
                    if (!level.hasChunkAt(pos)) continue;
                    BlockState st = level.getBlockState(pos);
                    if (st.isAir()) continue;
                    if (st.is(BlockTags.DRAGON_IMMUNE) || NEVER_BREAK.contains(st.getBlock())) continue;
                    if (st.getDestroySpeed(level, pos) < 0) continue;
                    if (level.getRandom().nextDouble() >= cfg.blockBreakChance) continue;
                    level.removeBlock(pos, false);
                    budget.useBlock();
                }
    }

    private void fireAt(ServerLevel level, DragonData d, ServerPlayer target, long now) {
        V3 f = d.vel.norm();
        Vec3 head = new Vec3(d.pos.x() + f.x() * 8, d.pos.y() + 1, d.pos.z() + f.z() * 8);
        Vec3 dir = new Vec3(target.getX(), target.getY(0.5), target.getZ()).subtract(head).normalize();
        // Constructor shape may differ in 26.3 (Level, LivingEntity, Vec3). Adjust if it does not compile.
        DragonFireball fb = new DragonFireball(level, d.entity, dir);
        fb.setPos(head.x, head.y, head.z);
        level.addFreshEntity(fb);
        d.firingUntil = now + 40;
    }

    /** Shortens breath cloud lifetime and enforces the global cap (oldest clouds removed first). */
    private void limitClouds(ServerLevel level) {
        List<AreaEffectCloud> mine = new ArrayList<>();
        for (AreaEffectCloud c : level.getEntities(EntityTypeTest.forClass(AreaEffectCloud.class), x -> x.getOwner() instanceof EnderDragon)) {
            if (!c.entityTags().contains(TAG_CLOUD)) {
                c.addTag(TAG_CLOUD);
                c.setDuration(cfg.breathCloudSeconds * 20);
            }
            mine.add(c);
        }
        if (mine.size() <= cfg.maxBreathClouds) return;
        mine.sort(Comparator.comparingInt((AreaEffectCloud c) -> c.tickCount).reversed());
        for (int i = 0; i < mine.size() - cfg.maxBreathClouds; i++) {
            AreaEffectCloud c = mine.get(i);
            level.sendParticles(ParticleTypes.POOF, c.getX(), c.getY(), c.getZ(), 8, 1, 0.3, 1, 0.02);
            c.discard();
        }
    }

    /** One manager heals every dragon instead of every dragon scanning for crystals. */
    private void healFromCrystals(ServerLevel level) {
        if (!state.fightActive) return;
        List<? extends EndCrystal> crystals = level.getEntities(EntityTypeTest.forClass(EndCrystal.class), c -> true);
        if (crystals.isEmpty()) return;
        double r2 = cfg.crystalHealRange * cfg.crystalHealRange;
        float amt = (float) cfg.crystalHealPerSecond;
        for (DragonData d : list) {
            if (d.dying || d.entity.isDeadOrDying() || d.entity.getHealth() >= d.entity.getMaxHealth()) continue;
            for (EndCrystal c : crystals) {
                double dx = c.getX() - d.pos.x(), dy = c.getY() - d.pos.y(), dz = c.getZ() - d.pos.z();
                if (dx * dx + dy * dy + dz * dz <= r2) { d.entity.heal(amt); break; }
            }
        }
    }

    // =====================================================================================
    // Death, XP, portal
    // =====================================================================================

    private void startDeath(DragonData d, long now) {
        d.dying = true;
        d.entity.setHealth(0f);   // vanilla clamps lethal hits to 1 HP and stalls; finish the dragon
        // Vanilla death sound (vanilla plays it for the whole dimension; 12.0 volume carries ~190 blocks).
        d.entity.level().playSound(null, d.pos.x(), d.pos.y(), d.pos.z(), SoundEvents.ENDER_DRAGON_DEATH, SoundSource.HOSTILE, 12.0f, 1.0f);
        d.deathStart = now;
        d.deathLen = rangeInt(hash(state.seed, d.id, 0, P_DEATH), cfg.deathTicksMin, cfg.deathTicksMax);
        removeFromGroup(d);
        d.groupId = -1;
        d.vel = V3.ZERO;
    }

    /** @return true once the dragon has been removed. */
    private boolean tickDeath(ServerLevel level, DragonData d, long now, List<ServerPlayer> players) {
        long t = now - d.deathStart;
        if (t % 4 == 0) {
            level.sendParticles(ParticleTypes.EXPLOSION, d.pos.x() + (unit(hash(state.seed, d.id, t, 31)) - 0.5) * 12,
                    d.pos.y() + (unit(hash(state.seed, d.id, t, 32)) - 0.5) * 6,
                    d.pos.z() + (unit(hash(state.seed, d.id, t, 33)) - 0.5) * 12, 1, 0, 0, 0, 0);
        }
        if (t < d.deathLen) return false;
        giveXp(level, d, players);
        d.entity.discard();
        state.kills++;
        if (state.fightActive && alive() == 0 && state.totalSpawned > 0) endFight(level, cfg.portalDependent);
        return true;
    }

    private void giveXp(ServerLevel level, DragonData d, List<ServerPlayer> players) {
        ServerPlayer killer = d.entity.getLastHurtByMob() instanceof ServerPlayer sp ? sp : nearestPlayer(players, d.pos);
        int total = cfg.xpPerDragon;
        int orbs = rangeInt(hash(state.seed, d.id, 0, P_XPORBS), 3, 6);
        int visible = total * 6 / 10;
        int each = Math.max(1, visible / orbs);
        double ox, oy, oz;
        if (killer != null) { ox = killer.getX(); oy = killer.getY() + 1; oz = killer.getZ(); }
        else {
            // No player around: put orbs on the main island, never over the void.
            int cx = (int) cfg.centerX, cz = (int) cfg.centerZ;
            ox = cx + 0.5; oz = cz + 0.5;
            oy = level.getHeight(Heightmap.Types.MOTION_BLOCKING, cx, cz) + 1;
        }
        for (int i = 0; i < orbs; i++) {
            level.addFreshEntity(new ExperienceOrb(level, ox + (i - orbs / 2.0) * 0.5, oy, oz, each));
        }
        int rest = total - each * orbs;
        if (rest > 0) {
            if (killer != null) killer.giveExperiencePoints(rest);
            else level.addFreshEntity(new ExperienceOrb(level, ox, oy, oz, rest));
        }
    }

    /** Y of the fountain's bottom layer (cached the first time it is needed). */
    private int fountainY(ServerLevel level) {
        if (!state.portalYKnown) {
            state.portalY = level.getHeight(Heightmap.Types.MOTION_BLOCKING, (int) cfg.centerX, (int) cfg.centerZ);
            state.portalYKnown = true;
        }
        return state.portalY;
    }

    /** Builds the exit-portal fountain. open = portal blocks inside; closed = solid bedrock inside. */
    public void setPortal(ServerLevel level, boolean open) {
        int cx = (int) cfg.centerX, cz = (int) cfg.centerZ, y = fountainY(level);
        for (int dx = -4; dx <= 4; dx++) {
            for (int dz = -4; dz <= 4; dz++) {
                double dist = Math.sqrt(dx * dx + dz * dz);
                if (dist > 3.5) continue;
                BlockPos at = new BlockPos(cx + dx, y, cz + dz);
                level.setBlockAndUpdate(at.below(), Blocks.BEDROCK.defaultBlockState());
                if (dx == 0 && dz == 0) continue;
                level.setBlockAndUpdate(at, (dist > 2.5 || !open) ? Blocks.BEDROCK.defaultBlockState() : Blocks.END_PORTAL.defaultBlockState());
            }
        }
        for (int i = 0; i < 4; i++) level.setBlockAndUpdate(new BlockPos(cx, y + i, cz), Blocks.BEDROCK.defaultBlockState());
        state.portalOpen = open;
    }

    /** Dragon egg on top of the fountain pillar (builds the closed fountain first if needed). */
    public void setEgg(ServerLevel level, boolean present) {
        setPortal(level, state.portalOpen);
        BlockPos at = new BlockPos((int) cfg.centerX, fountainY(level) + 4, (int) cfg.centerZ);
        level.setBlockAndUpdate(at, present ? Blocks.DRAGON_EGG.defaultBlockState() : Blocks.AIR.defaultBlockState());
    }

    /** Opens (builds) or closes (removes) the first `count` of the 20 end gateways on the ring of radius 96. */
    public int setGateways(ServerLevel level, boolean open, int count) {
        int n = 0;
        for (int i = 0; i < 20 && n < count; i++) {
            double ang = 2 * Math.PI * i / 20.0;
            BlockPos o = new BlockPos((int) Math.floor(cfg.centerX + 96 * Math.cos(ang)), 75, (int) Math.floor(cfg.centerZ + 96 * Math.sin(ang)));
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -2; dy <= 2; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        boolean mx = dx == 0, my = dy == 0, mz = dz == 0, cap = Math.abs(dy) == 2;
                        BlockState st;
                        if (!open) st = Blocks.AIR.defaultBlockState();
                        else if (mx && my && mz) st = Blocks.END_GATEWAY.defaultBlockState();
                        else if (my) st = Blocks.AIR.defaultBlockState();
                        else if (cap && mx && mz) st = Blocks.BEDROCK.defaultBlockState();
                        else if ((mx || mz) && !cap) st = Blocks.BEDROCK.defaultBlockState();
                        else st = Blocks.AIR.defaultBlockState();
                        level.setBlockAndUpdate(o.offset(dx, dy, dz), st);
                    }
                }
            }
            n++;
        }
        return n;
    }

    /** Ends the fight. openThings = open the exit portal and spawn the egg, like the vanilla first kill. */
    public void endFight(ServerLevel level, boolean openThings) {
        state.fightActive = false;
        if (openThings) openPortal(level);
    }

    private void openPortal(ServerLevel level) {
        setPortal(level, true);
        setEgg(level, true);
        for (ServerPlayer p : level.players()) p.sendSystemMessage(Component.literal("[Dragon Swarm] The exit portal has opened."));
    }

    // =====================================================================================
    // Helpers
    // =====================================================================================

    private EntityType<? extends EnderDragon> dragonTypeCache;

    /** Finds the ender dragon entity type by asking the game's entity registry. */
    @SuppressWarnings("unchecked")
    private EntityType<? extends EnderDragon> dragonType(ServerLevel level) {
        if (dragonTypeCache != null) return dragonTypeCache;
        for (EntityType<?> t : net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE) {
            String key = String.valueOf(net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(t));
            if (!key.endsWith("ender_dragon")) continue;
            Entity e = t.create(level, EntitySpawnReason.COMMAND);
            if (e instanceof EnderDragon) {
                e.discard();
                dragonTypeCache = (EntityType<? extends EnderDragon>) t;
                return dragonTypeCache;
            }
        }
        throw new IllegalStateException("Could not find the ender dragon entity type in the registry");
    }

    /** True if the block at this point has a collision shape (island, player builds, ...). */
    private boolean solidAt(ServerLevel level, V3 p) {
        BlockPos bp = BlockPos.containing(p.x(), p.y(), p.z());
        if (!level.hasChunkAt(bp)) return false;
        BlockState st = level.getBlockState(bp);
        return !st.isAir() && !st.getCollisionShape(level, bp).isEmpty();
    }

    /** Height of the highest block at x,z (or the arena floor if that chunk is not loaded). */
    private double groundY(double x, double z) {
        ServerLevel lvl = server.getLevel(Level.END);
        if (lvl == null) return cfg.bottomY;
        BlockPos bp = BlockPos.containing(x, 64, z);
        if (!lvl.hasChunkAt(bp)) return cfg.bottomY;
        return lvl.getHeight(Heightmap.Types.MOTION_BLOCKING, (int) Math.floor(x), (int) Math.floor(z));
    }

    /** Steering away from blocks ahead of or below the dragon: mostly up, plus a little back. */
    private V3 terrainPush(ServerLevel level, DragonData d) {
        V3 dir = d.vel.norm();
        if (dir.lenSq() < 0.5) return V3.ZERO;
        V3 push = V3.ZERO;
        double[] looks = {10, 22, 36};
        for (int i = 0; i < looks.length; i++) {
            if (blockedAt(level, d.pos.add(dir.mul(looks[i] * Math.max(1.0, d.vel.len()))), dir)) {
                double w = 1.0 - i * 0.3;
                push = push.add(new V3(0, 1.5 * w, 0)).add(new V3(-dir.x(), 0, -dir.z()).mul(1.0 * w));
            }
        }
        if (solidAt(level, d.pos.add(new V3(0, -14, 0)))) push = push.add(new V3(0, 0.8, 0));
        return push;
    }

    /** Visual-only dragons: no AI, no logic. The mixin cancels vanilla aiStep for them on the server. */
    public int spawnStatic(ServerLevel level, List<V3> pts, float yaw) {
        int n = 0;
        for (V3 p : pts) {
            EnderDragon e = dragonType(level).create(level, EntitySpawnReason.COMMAND);
            if (e == null) continue;
            e.setPos(p.x(), p.y(), p.z());
            e.setYRot(yaw);
            e.yBodyRot = yaw;
            e.yHeadRot = yaw;
            e.setNoGravity(true);
            e.setSilent(true);
            e.setPersistenceRequired();
            e.setDeltaMovement(0.8, 0, 0);   // the client animates wing flapping from movement speed
            e.addTag(TAG_STATIC);
            level.addFreshEntity(e);
            n++;
        }
        return n;
    }

    /** Removes every loaded static dragon in every dimension. */
    public int clearStatic() {
        int n = 0;
        for (ServerLevel lvl : server.getAllLevels()) {
            for (EnderDragon e : lvl.getEntities(EntityTypeTest.forClass(EnderDragon.class), SwarmMod::isStatic)) {
                e.discard();
                n++;
            }
        }
        return n;
    }

    private static ServerPlayer playerById(List<ServerPlayer> players, UUID id) {
        if (id == null) return null;
        for (ServerPlayer p : players) if (p.getUUID().equals(id)) return p;
        return null;
    }

    /** While a player is above hunterAboveY, keep about hunterCount dragons (whole groups) hunting them. */
    private void updateHunters(long now, List<ServerPlayer> players) {
        for (ServerPlayer pl : players) {
            if (pl.isSpectator() || pl.getY() <= cfg.hunterAboveY) continue;
            UUID id = pl.getUUID();
            int assigned = 0;
            for (SwarmParent p : parents.values()) {
                if (p.hunting && id.equals(p.huntTarget)) { assigned += p.members.size(); p.chaseEnd = now + 200; }
            }
            if (assigned >= cfg.hunterCount) continue;
            V3 pp = new V3(pl.getX(), pl.getY(), pl.getZ());
            List<SwarmParent> free = new ArrayList<>();
            for (SwarmParent p : parents.values()) if (!p.hunting && !p.members.isEmpty()) free.add(p);
            free.sort(Comparator.comparingDouble(p -> p.pos.distSq(pp)));
            for (SwarmParent p : free) {
                if (assigned >= cfg.hunterCount) break;
                p.hunting = true;
                p.huntTarget = id;
                p.mode = SwarmParent.Mode.CHASE;
                p.chaseEnd = now + 200;
                assigned += p.members.size();
            }
        }
    }

    /** Fallback only: removes the default vanilla dragon if the fight-blocker mixin is not detected. */
    private void removeVanillaDragons(ServerLevel level) {
        if (SwarmMod.fightMixinWorking || !cfg.removeVanillaDragon) return;
        for (EnderDragon e : level.getEntities(EntityTypeTest.forClass(EnderDragon.class),
                x -> !SwarmMod.isSwarm(x) && !SwarmMod.isStatic(x))) {
            e.discard();
        }
    }

    /** True if any part of a dragon centred at p (head, tail, wings, body) would be inside a solid block. */
    private boolean blockedAt(ServerLevel level, V3 p, V3 dir) {
        V3 f = new V3(dir.x(), 0, dir.z()).norm();
        if (f.lenSq() < 1e-6) f = new V3(0, 0, 1);
        V3 r = new V3(-f.z(), 0, f.x());
        return solidAt(level, p)
                || solidAt(level, p.add(f.mul(7)))
                || solidAt(level, p.add(f.mul(-9)))
                || solidAt(level, p.add(r.mul(5)))
                || solidAt(level, p.add(r.mul(-5)))
                || solidAt(level, p.add(new V3(0, -2, 0)))
                || solidAt(level, p.add(new V3(0, 3, 0)));
    }

    /** Samples the whole move every 3 blocks so thin walls cannot be skipped. */
    private boolean pathBlocked(ServerLevel level, V3 from, V3 to, V3 heading) {
        V3 seg = to.sub(from);
        int n = Math.max(1, (int) Math.ceil(seg.len() / 3.0));
        V3 h = seg.lenSq() < 1e-6 ? heading : seg;
        for (int i = 1; i <= n; i++) {
            if (blockedAt(level, from.add(seg.mul((double) i / n)), h)) return true;
        }
        return false;
    }

    private static V3 capPitch(V3 d, double maxY) {
        if (Math.abs(d.y()) <= maxY) return d;
        double y = Math.signum(d.y()) * maxY;
        double h = Math.hypot(d.x(), d.z());
        if (h < 1e-9) return new V3(0, y, 0).norm();
        double k = Math.sqrt(1 - y * y) / h;
        return new V3(d.x() * k, y, d.z() * k);
    }

    /** Each dragon slowly circles its slot with its own rate and bobs vertically, so flocks look organic. */
    private V3 orbit(DragonData d, SwarmParent p, V3 slotW, long now) {
        V3 rel = slotW.sub(p.pos);
        double a = d.orbitPhase + d.orbitRate * now;
        double c = Math.cos(a), sn = Math.sin(a);
        double bob = Math.sin(now * 0.015 + d.orbitPhase * 3) * 6;
        return p.pos.add(new V3(rel.x() * c - rel.z() * sn, rel.y() + bob, rel.x() * sn + rel.z() * c));
    }

    private static double distSq(Entity e, V3 p) {
        double dx = e.getX() - p.x(), dy = e.getY() - p.y(), dz = e.getZ() - p.z();
        return dx * dx + dy * dy + dz * dz;
    }

    private static ServerPlayer nearestPlayer(List<ServerPlayer> players, V3 p) {
        ServerPlayer best = null;
        double bd = Double.MAX_VALUE;
        for (ServerPlayer pl : players) {
            if (pl.isSpectator()) continue;
            double dd = distSq(pl, p);
            if (dd < bd) { bd = dd; best = pl; }
        }
        return best;
    }
}
