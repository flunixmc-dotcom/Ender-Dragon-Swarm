package com.dragonswarm.mixin;

import com.dragonswarm.SwarmMod;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Turns off the vanilla dragon fight entirely: no default dragon in new worlds, no automatic portal,
 * egg or gateways. The swarm (SwarmManager) runs its own fight, started by /enderdragon spawn or /endfight start.
 * String target + require = 0: if the class or method is named differently, the game still starts
 * (/endfight status then shows "vanillaFightBlocked=NOT DETECTED" and a fallback removes the vanilla dragon).
 */
@Mixin(targets = "net.minecraft.world.level.dimension.end.EndDragonFight")
public abstract class EndFightMixin {
    @Inject(method = "tick", at = @At("HEAD"), cancellable = true, require = 0)
    private void dragonswarm$noVanillaFight(CallbackInfo ci) {
        SwarmMod.fightMixinWorking = true;
        ci.cancel();
    }
}
