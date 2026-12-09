package com.dragonswarm.mixin;

import com.dragonswarm.SwarmMod;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Replaces vanilla dragon AI and death handling for swarm dragons only.
 * Server-side only: the client keeps vanilla behaviour, so rendering and visuals are untouched
 * (tags are not synced to clients, which is exactly what we want here).
 */
@Mixin(EnderDragon.class)
public abstract class DragonMixin {

    /** Skip phases, perching, targeting, crystals and boss-fight logic. SwarmManager moves the dragon. */
    @Inject(method = "aiStep", at = @At("HEAD"), cancellable = true)
    private void dragonswarm$skipVanillaAi(CallbackInfo ci) {
        EnderDragon self = (EnderDragon) (Object) this;
        if (!self.level().isClientSide() && (SwarmMod.isSwarm(self) || SwarmMod.isStatic(self))) ci.cancel();
    }

    /** Skip the 200-tick vanilla death (XP, portal). SwarmManager runs the short 40-60 tick version. */
    @Inject(method = "tickDeath", at = @At("HEAD"), cancellable = true)
    private void dragonswarm$skipVanillaDeath(CallbackInfo ci) {
        EnderDragon self = (EnderDragon) (Object) this;
        if (!self.level().isClientSide() && SwarmMod.isSwarm(self)) ci.cancel();
    }
}
