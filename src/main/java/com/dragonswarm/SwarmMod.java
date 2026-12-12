package com.dragonswarm;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.player.Player;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Entry point. Everything is server-side; no client code, no client mixins. */
public class SwarmMod implements ModInitializer {
    public static final String ID = "dragonswarm";
    public static final Logger LOG = LoggerFactory.getLogger(ID);

    private static SwarmManager manager;
    /** Set by the fight-blocker mixin the first time it runs. */
    public static volatile boolean fightMixinWorking;

    public static SwarmManager manager() { return manager; }

    /** Swarm membership lives in an entity tag, so it survives saves with no NBT mixin. */
    public static boolean isSwarm(Entity e) {
        // If entityTags() does not exist in 26.3, try getTags().
        return e.entityTags().contains(SwarmManager.TAG_SWARM);
    }

    /** Visual-only dragons made by /enderdragonstatic. */
    public static boolean isStatic(Entity e) {
        return e.entityTags().contains(SwarmManager.TAG_STATIC);
    }

    @Override
    public void onInitialize() {
        ServerLifecycleEvents.SERVER_STARTED.register(server -> manager = new SwarmManager(server));
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            if (manager != null) {
                manager.save();
                manager.shutdown();
                manager = null;
            }
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (manager != null) manager.tick();
        });
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            if (manager != null) manager.onJoin(handler.getPlayer());
        });
        // Static (thumbnail) dragons cannot be hurt.
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) ->
                !(entity instanceof EnderDragon && isStatic(entity)));
        // Extra damage from players (any weapon) against swarm dragons.
        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, baseDamageTaken, damageTaken, blocked) -> {
            if (manager == null || blocked || damageTaken <= 0) return;
            if (!(entity instanceof EnderDragon) || !isSwarm(entity)) return;
            if (!(source.getEntity() instanceof Player)) return;
            float extra = damageTaken * (float) (manager.cfg.weaponDamageMultiplier - 1.0);
            if (extra > 0) entity.setHealth(Math.max(0f, entity.getHealth() - extra));
        });
        CommandRegistrationCallback.EVENT.register(SwarmCommands::register);
    }
}
