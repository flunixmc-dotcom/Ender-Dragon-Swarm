package com.dragonswarm;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.coordinates.Vec3Argument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.function.Predicate;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

/** Brigadier registration. Everything needs permission level 2. */
public final class SwarmCommands {
    private SwarmCommands() {}

    /** Permission level 2. If this does not compile on 26.3, use the template's permission helper. */
    private static Predicate<CommandSourceStack> perm() {
        return Commands.hasPermission(Commands.LEVEL_GAMEMASTERS);
    }

    public static void register(CommandDispatcher<CommandSourceStack> d, CommandBuildContext ctx, Commands.CommandSelection env) {
        // /enderdragon also hosts copies of the other commands, so if /range clashes with another
        // mod you can use /enderdragon range ... instead.
        d.register(literal("enderdragon").requires(perm())
                .then(spawn())
                .then(literal("freeze").executes(c -> freeze(c, true)))
                .then(literal("unfreeze").executes(c -> freeze(c, false)))
                .then(literal("despawn")
                        .executes(c -> despawn(c, null))
                        .then(argument("count", IntegerArgumentType.integer(1))
                                .executes(c -> despawn(c, IntegerArgumentType.getInteger(c, "count")))))
                .then(literal("status").executes(SwarmCommands::status))
                .then(literal("followrange")
                        .then(argument("minY", IntegerArgumentType.integer(-64, 2000))
                                .then(argument("maxY", IntegerArgumentType.integer(-64, 2000)).executes(c -> {
                                    SwarmManager m = need(c);
                                    if (m == null) return 0;
                                    m.cfg.chaseMinY = IntegerArgumentType.getInteger(c, "minY");
                                    m.cfg.chaseMaxY = IntegerArgumentType.getInteger(c, "maxY");
                                    msg(c, "Groups can chase you when you are below Y " + (int) m.cfg.chaseMinY
                                            + " or above Y " + (int) m.cfg.chaseMaxY + ".");
                                    return 1;
                                }))))
                .then(literal("portal").executes(c -> {
                    SwarmManager m = SwarmMod.manager();
                    if (m != null) m.forceOpenPortal();
                    return 1;
                }))
                .then(literal("hunters")
                        .then(argument("aboveY", IntegerArgumentType.integer(-64, 2000))
                                .then(argument("count", IntegerArgumentType.integer(0)).executes(c -> {
                                    SwarmManager m = need(c);
                                    if (m == null) return 0;
                                    m.cfg.hunterAboveY = IntegerArgumentType.getInteger(c, "aboveY");
                                    m.cfg.hunterCount = IntegerArgumentType.getInteger(c, "count");
                                    msg(c, "About " + m.cfg.hunterCount + " dragons hunt you while you are above Y " + (int) m.cfg.hunterAboveY + ".");
                                    return 1;
                                }))))
                .then(parentnumber())
                .then(range())
                .then(globalrandom())
                .then(portalDependent()));
        d.register(parentnumber());
        d.register(range());
        d.register(globalrandom());
        d.register(staticDragons());
        d.register(endFight());
    }

    // ---- /enderdragon spawn <count> [<x y z>] [triangle|crammed] [layoutSeed] -----------------

    private static LiteralArgumentBuilder<CommandSourceStack> spawn() {
        RequiredArgumentBuilder<CommandSourceStack, Integer> count = argument("count", IntegerArgumentType.integer(1));
        count.executes(c -> doSpawn(c, null, "triangle", 0));
        // spawn <count> <layout> [seed]
        count.then(layoutArg().executes(c -> doSpawn(c, null, StringArgumentType.getString(c, "layout"), 0))
                .then(argument("layoutSeed", LongArgumentType.longArg())
                        .executes(c -> doSpawn(c, null, StringArgumentType.getString(c, "layout"), LongArgumentType.getLong(c, "layoutSeed")))));
        // spawn <count> <x y z> [layout] [seed]
        count.then(argument("pos", Vec3Argument.vec3())
                .executes(c -> doSpawn(c, Vec3Argument.getVec3(c, "pos"), "triangle", 0))
                .then(layoutArg().executes(c -> doSpawn(c, Vec3Argument.getVec3(c, "pos"), StringArgumentType.getString(c, "layout"), 0))
                        .then(argument("layoutSeed", LongArgumentType.longArg())
                                .executes(c -> doSpawn(c, Vec3Argument.getVec3(c, "pos"), StringArgumentType.getString(c, "layout"), LongArgumentType.getLong(c, "layoutSeed"))))));
        return literal("spawn").then(count);
    }

    private static RequiredArgumentBuilder<CommandSourceStack, String> layoutArg() {
        return argument("layout", StringArgumentType.word())
                .suggests((c, b) -> SharedSuggestionProvider.suggest(List.of("triangle", "crammed"), b));
    }

    private static int doSpawn(CommandContext<CommandSourceStack> c, Vec3 pos, String layout, long layoutSeed) {
        SwarmManager m = need(c);
        if (m == null) return 0;
        if (!layout.equals("triangle") && !layout.equals("crammed")) {
            c.getSource().sendFailure(Component.literal("Layout must be triangle or crammed"));
            return 0;
        }
        ServerLevel end = c.getSource().getServer().getLevel(Level.END);
        if (end == null) return 0;
        int want = IntegerArgumentType.getInteger(c, "count");
        int got = m.enqueueSpawn(end, pos == null ? null : new V3(pos.x, pos.y, pos.z), layout.equals("crammed"), layoutSeed, want);
        msg(c, "Spawning " + got + " dragons" + (got < want ? " (capped at " + m.cfg.totalDragonCap + ")" : "") + ". Alive+queued: " + m.alive());
        return got;
    }

    private static int freeze(CommandContext<CommandSourceStack> c, boolean f) {
        SwarmManager m = need(c);
        if (m == null) return 0;
        m.setFrozen(f);
        msg(c, f ? "Swarm frozen (damage still applies)." : "Swarm unfrozen.");
        return 1;
    }

    private static int despawn(CommandContext<CommandSourceStack> c, Integer n) {
        SwarmManager m = need(c);
        if (m == null) return 0;
        int r = m.despawn(n);
        msg(c, "Despawned " + r + " dragons silently.");
        return r;
    }

    private static int status(CommandContext<CommandSourceStack> c) {
        SwarmManager m = need(c);
        if (m == null) return 0;
        msg(c, "alive=" + m.alive() + " queued=" + m.pendingCount() + " groups=" + m.groupCount()
                + " totalSpawned=" + m.state.totalSpawned + " kills=" + m.state.kills
                + " epoch=" + m.state.epoch + " seed=" + m.state.seed + " frozen=" + m.state.frozen);
        return 1;
    }

    // ---- /parentnumber ------------------------------------------------------------------------

    private static LiteralArgumentBuilder<CommandSourceStack> parentnumber() {
        return literal("parentnumber").requires(perm())
                .then(literal("size").then(argument("value", IntegerArgumentType.integer(3, 500)).executes(c -> {
                    SwarmManager m = need(c);
                    if (m == null) return 0;
                    m.cfg.groupSize = IntegerArgumentType.getInteger(c, "value");
                    msg(c, "Group size " + m.cfg.groupSize + " (applies to new spawns; existing groups rebalance gradually).");
                    return 1;
                })))
                .then(literal("group_offset").then(argument("value", IntegerArgumentType.integer(0, 20)).executes(c -> {
                    SwarmManager m = need(c);
                    if (m == null) return 0;
                    m.cfg.groupOffset = IntegerArgumentType.getInteger(c, "value");
                    msg(c, m.cfg.groupOffset == 0 ? "Shuffling disabled (single-swarm mode)." : "Shuffle multiplier " + m.cfg.groupOffset);
                    return 1;
                })))
                .then(literal("distance_offset").then(argument("value", IntegerArgumentType.integer(1)).executes(c -> {
                    SwarmManager m = need(c);
                    if (m == null) return 0;
                    m.cfg.distanceOffset = IntegerArgumentType.getInteger(c, "value");
                    msg(c, "Parent spread " + m.cfg.distanceOffset);
                    return 1;
                })));
    }

    // ---- /range -------------------------------------------------------------------------------

    private static LiteralArgumentBuilder<CommandSourceStack> range() {
        return literal("range").requires(perm())
                .then(literal("center").then(argument("pos", Vec3Argument.vec3()).executes(c -> {
                    SwarmManager m = need(c);
                    if (m == null) return 0;
                    Vec3 p = Vec3Argument.getVec3(c, "pos");
                    m.cfg.centerX = p.x;
                    m.cfg.centerZ = p.z;
                    msg(c, "Arena center set to " + (int) p.x + ", " + (int) p.z + " (Y is ignored).");
                    return 1;
                })))
                .then(literal("offset").then(argument("value", IntegerArgumentType.integer(0, 200)).executes(c -> {
                    SwarmManager m = need(c);
                    if (m == null) return 0;
                    m.cfg.aimErrorRadius = IntegerArgumentType.getInteger(c, "value");
                    msg(c, "Aim inaccuracy radius " + m.cfg.aimErrorRadius);
                    return 1;
                })))
                .then(literal("size").then(argument("r", IntegerArgumentType.integer(20, 5000))
                        .then(argument("up", IntegerArgumentType.integer(-64, 2000))
                                .then(argument("down", IntegerArgumentType.integer(-512, 2000)).executes(c -> {
                                    SwarmManager m = need(c);
                                    if (m == null) return 0;
                                    int up = IntegerArgumentType.getInteger(c, "up"), down = IntegerArgumentType.getInteger(c, "down");
                                    if (up <= down) {
                                        c.getSource().sendFailure(Component.literal("up must be greater than down"));
                                        return 0;
                                    }
                                    m.cfg.radius = IntegerArgumentType.getInteger(c, "r");
                                    m.cfg.topY = up;
                                    m.cfg.bottomY = down;
                                    msg(c, "Arena: radius " + m.cfg.radius + ", Y " + down + " to " + up + ". Outside dragons steer back gradually.");
                                    return 1;
                                })))));
    }

    // ---- /globalrandom [int] -------------------------------------------------------------------

    private static LiteralArgumentBuilder<CommandSourceStack> globalrandom() {
        return literal("globalrandom").requires(perm())
                .executes(c -> {
                    SwarmManager m = need(c);
                    if (m == null) return 0;
                    msg(c, "Seed: " + m.state.seed);
                    return 1;
                })
                .then(argument("seed", IntegerArgumentType.integer()).executes(c -> {
                    SwarmManager m = need(c);
                    if (m == null) return 0;
                    m.setSeed(IntegerArgumentType.getInteger(c, "seed"));
                    msg(c, "Seed set to " + m.state.seed + ". Epoch cycle restarted; stored cooldowns and transits are unchanged.");
                    return 1;
                }));
    }

    // ---- helpers ------------------------------------------------------------------------------

    // ---- /enderdragon portaldependent [true|false] -------------------------------------------

    private static LiteralArgumentBuilder<CommandSourceStack> portalDependent() {
        return literal("portaldependent")
                .executes(c -> {
                    SwarmManager m = need(c);
                    if (m == null) return 0;
                    msg(c, "portaldependent = " + m.cfg.portalDependent);
                    return 1;
                })
                .then(argument("value", BoolArgumentType.bool()).executes(c -> {
                    SwarmManager m = need(c);
                    if (m == null) return 0;
                    m.cfg.portalDependent = BoolArgumentType.getBool(c, "value");
                    msg(c, m.cfg.portalDependent
                            ? "Portal dependent: the exit portal and egg open when the last dragon dies."
                            : "Portal independent: dragons have nothing to do with the portal.");
                    return 1;
                }));
    }

    // ---- /enderdragonstatic <count> facing <direction> shape <shape> [spacing] [vertical] -------

    private static final List<String> STATIC_DIRS = List.of("north", "south", "east", "west",
            "northeast", "northwest", "southeast", "southwest", "me");
    private static final List<String> STATIC_SHAPES = List.of("square", "circle", "triangle", "cube");

    private static LiteralArgumentBuilder<CommandSourceStack> staticDragons() {
        RequiredArgumentBuilder<CommandSourceStack, String> shape = argument("shape", StringArgumentType.word())
                .suggests((c, b) -> SharedSuggestionProvider.suggest(STATIC_SHAPES, b));
        shape.executes(c -> doStatic(c, 18, false));
        shape.then(literal("vertical").executes(c -> doStatic(c, 18, true)));
        shape.then(argument("spacing", IntegerArgumentType.integer(2, 200))
                .executes(c -> doStatic(c, IntegerArgumentType.getInteger(c, "spacing"), false))
                .then(literal("vertical").executes(c -> doStatic(c, IntegerArgumentType.getInteger(c, "spacing"), true))));
        return literal("enderdragonstatic").requires(perm())
                .then(literal("clear").executes(c -> {
                    SwarmManager m = need(c);
                    if (m == null) return 0;
                    int n = m.clearStatic();
                    msg(c, "Removed " + n + " static dragons (loaded ones only).");
                    return n;
                }))
                .then(argument("count", IntegerArgumentType.integer(1))
                        .then(literal("facing")
                                .then(argument("direction", StringArgumentType.word())
                                        .suggests((c, b) -> SharedSuggestionProvider.suggest(STATIC_DIRS, b))
                                        .then(literal("shape").then(shape)))));
    }

    private static int doStatic(CommandContext<CommandSourceStack> c, int spacing, boolean vertical)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        SwarmManager m = need(c);
        if (m == null) return 0;
        ServerPlayer player = c.getSource().getPlayerOrException();
        int count = IntegerArgumentType.getInteger(c, "count");
        String dir = StringArgumentType.getString(c, "direction").toLowerCase();
        String shape = StringArgumentType.getString(c, "shape").toLowerCase();
        if (!STATIC_DIRS.contains(dir) || !STATIC_SHAPES.contains(shape)) {
            c.getSource().sendFailure(Component.literal("Direction: " + STATIC_DIRS + "  Shape: " + STATIC_SHAPES));
            return 0;
        }

        Vec3 look = player.getLookAngle();
        double lh = Math.hypot(look.x, look.z);
        double lx = lh < 1e-4 ? 0 : look.x / lh, lz = lh < 1e-4 ? -1 : look.z / lh;
        double fx, fz;
        switch (dir) {
            case "north" -> { fx = 0; fz = -1; }
            case "south" -> { fx = 0; fz = 1; }
            case "east" -> { fx = 1; fz = 0; }
            case "west" -> { fx = -1; fz = 0; }
            case "northeast" -> { fx = 0.7071; fz = -0.7071; }
            case "northwest" -> { fx = -0.7071; fz = -0.7071; }
            case "southeast" -> { fx = 0.7071; fz = 0.7071; }
            case "southwest" -> { fx = -0.7071; fz = 0.7071; }
            default -> { fx = -lx; fz = -lz; }       // "me": the dragons face you
        }
        // Dragon yaw convention: yaw = 180 - atan2(dx, dz) makes the head point along (dx, dz).
        float yaw = (float) (180.0 - Math.toDegrees(Math.atan2(fx, fz)));
        double rx = -fz, rz = fx;

        boolean wall = vertical && !shape.equals("cube");
        double ahead = wall ? 70 : 50;
        double up = (wall || shape.equals("cube")) ? 15 : 35;
        double cx = player.getX() + lx * ahead, cy = player.getY() + up, cz = player.getZ() + lz * ahead;

        List<V3> pts = new java.util.ArrayList<>();
        for (double[] q : staticPoints(shape, count, spacing, vertical)) {
            pts.add(new V3(cx + rx * q[0] + fx * q[2], cy + q[1], cz + rz * q[0] + fz * q[2]));
        }
        int n = m.spawnStatic(c.getSource().getLevel(), pts, yaw);
        msg(c, "Placed " + n + " static dragons (" + shape + (wall ? ", vertical" : "") + ") facing " + dir
                + ". Remove them with /enderdragonstatic clear");
        return n;
    }

    /** Local coordinates (right, up, forward) for each dragon. */
    private static List<double[]> staticPoints(String shape, int n, double s, boolean vertical) {
        List<double[]> out = new java.util.ArrayList<>();
        switch (shape) {
            case "square" -> {
                int side = (int) Math.ceil(Math.sqrt(n) - 1e-9);
                int rows = (int) Math.ceil(n / (double) side);
                for (int i = 0; i < n; i++) {
                    double u = (i % side - (side - 1) / 2.0) * s;
                    double v = (i / side - (rows - 1) / 2.0) * s;
                    out.add(vertical ? new double[]{u, v, 0} : new double[]{u, 0, v});
                }
            }
            case "circle" -> {
                double r = n == 1 ? 0 : Math.max(s, n * s / (2 * Math.PI));
                for (int i = 0; i < n; i++) {
                    double ang = 2 * Math.PI * i / n;
                    double u = Math.cos(ang) * r, v = Math.sin(ang) * r;
                    out.add(vertical ? new double[]{u, v, 0} : new double[]{u, 0, v});
                }
            }
            case "triangle" -> {
                int rowsN = 0;
                while ((long) rowsN * (rowsN + 1) / 2 < n) rowsN++;
                int placed = 0;
                for (int k = 0; k < rowsN && placed < n; k++) {
                    int cnt = rowsN - k;
                    for (int i = 0; i < cnt && placed < n; i++, placed++) {
                        double u = (i - (cnt - 1) / 2.0) * s;
                        double v = (k - (rowsN - 1) / 2.0) * s;   // widest row at the back / bottom, point at the front / top
                        out.add(vertical ? new double[]{u, v, 0} : new double[]{u, 0, v});
                    }
                }
            }
            default -> {   // cube
                int side = (int) Math.ceil(Math.cbrt(n) - 1e-9);
                double h = (side - 1) / 2.0;
                for (int i = 0; i < n; i++) {
                    int x = i % side, y = (i / side) % side, z = i / (side * side);
                    out.add(new double[]{(x - h) * s, (y - h) * s, (z - h) * s});
                }
            }
        }
        return out;
    }

    // ---- /endfight start|stop|end|status|portal|egg|gateways ---------------------------------

    private static LiteralArgumentBuilder<CommandSourceStack> endFight() {
        return literal("endfight").requires(perm())
                .then(literal("start").executes(c -> {
                    SwarmManager m = need(c);
                    if (m == null) return 0;
                    m.state.fightActive = true;
                    msg(c, "End fight started: boss bar, crystal healing and the end-of-fight portal are on.");
                    return 1;
                }))
                .then(literal("stop").executes(c -> {
                    SwarmManager m = need(c);
                    if (m == null) return 0;
                    m.state.fightActive = false;
                    msg(c, "End fight stopped. Nothing opens. Dragons stay (remove them with /enderdragon despawn).");
                    return 1;
                }))
                .then(literal("end").executes(c -> {
                    SwarmManager m = need(c);
                    ServerLevel end = c.getSource().getServer().getLevel(Level.END);
                    if (m == null || end == null) return 0;
                    m.endFight(end, true);
                    msg(c, "End fight ended: exit portal and dragon egg opened.");
                    return 1;
                }))
                .then(literal("status").executes(c -> {
                    SwarmManager m = need(c);
                    if (m == null) return 0;
                    msg(c, "fight=" + (m.state.fightActive ? "ACTIVE" : "off") + " alive=" + m.alive()
                            + " portalOpen=" + m.state.portalOpen
                            + " vanillaFightBlocked=" + (SwarmMod.fightMixinWorking ? "yes" : "NOT DETECTED"));
                    return 1;
                }))
                .then(literal("portal")
                        .then(literal("open").executes(c -> portalCmd(c, true)))
                        .then(literal("close").executes(c -> portalCmd(c, false))))
                .then(literal("egg")
                        .then(literal("spawn").executes(c -> eggCmd(c, true)))
                        .then(literal("remove").executes(c -> eggCmd(c, false))))
                .then(literal("gateways")
                        .then(literal("open").executes(c -> gatewayCmd(c, true, 20))
                                .then(argument("count", IntegerArgumentType.integer(1, 20))
                                        .executes(c -> gatewayCmd(c, true, IntegerArgumentType.getInteger(c, "count")))))
                        .then(literal("close").executes(c -> gatewayCmd(c, false, 20))));
    }

    private static int portalCmd(CommandContext<CommandSourceStack> c, boolean open) {
        SwarmManager m = need(c);
        ServerLevel end = c.getSource().getServer().getLevel(Level.END);
        if (m == null || end == null) return 0;
        m.setPortal(end, open);
        msg(c, open ? "Exit portal opened." : "Exit portal closed.");
        return 1;
    }

    private static int eggCmd(CommandContext<CommandSourceStack> c, boolean present) {
        SwarmManager m = need(c);
        ServerLevel end = c.getSource().getServer().getLevel(Level.END);
        if (m == null || end == null) return 0;
        m.setEgg(end, present);
        msg(c, present ? "Dragon egg placed on the fountain." : "Dragon egg removed.");
        return 1;
    }

    private static int gatewayCmd(CommandContext<CommandSourceStack> c, boolean open, int count) {
        SwarmManager m = need(c);
        ServerLevel end = c.getSource().getServer().getLevel(Level.END);
        if (m == null || end == null) return 0;
        int n = m.setGateways(end, open, count);
        msg(c, (open ? "Opened " : "Closed ") + n + " end gateways.");
        return n;
    }

    private static SwarmManager need(CommandContext<CommandSourceStack> c) {
        SwarmManager m = SwarmMod.manager();
        if (m == null) c.getSource().sendFailure(Component.literal("Swarm manager is not running."));
        return m;
    }

    private static void msg(CommandContext<CommandSourceStack> c, String s) {
        c.getSource().sendSuccess(() -> Component.literal("[Dragon Swarm] " + s), true);
    }
}
