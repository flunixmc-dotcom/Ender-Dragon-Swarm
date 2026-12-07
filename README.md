# Ender Dragon Swarm (Fabric, Minecraft 26.3)

Server-side only. No client code, no rendering, no client mixins. `depends` is only minecraft, fabricloader, fabric-api (plus java 25).

## Setup
1. Go to https://fabricmc.net/develop, pick Minecraft 26.3, and copy **loader_version** and **loom_version** into `gradle.properties` (they are marked CHANGE_ME). Also copy the `gradle/wrapper` folder and `gradlew` scripts from the template into this folder.
2. `./gradlew build`. The jar lands in `build/libs/`. Drop it in the mods folder next to Fabric API, Sodium, Iris, etc.
3. Use **Normal or harder difficulty** (Peaceful removes dragons).
4. Set simulation distance to 20+ (or `/forceload add -320 -320 320 320` in the End).
5. Go to the End and run `/enderdragon spawn 300`.

## The first-visit vanilla dragon
Entering the End for the first time starts the vanilla fight and spawns a normal dragon. Swarm logic ignores it (it has no swarm tag). Either kill it first, or `/kill @e[type=ender_dragon,tag=!swarm_dragon]` before spawning.

## How it works (short)
- Swarm membership, group id, next shuffle time and breaker flag live in **entity tags** (`swarm_dragon`, `swarm_g<N>`, `swarm_ns<tick>`, `swarm_breaker`), so they persist with no NBT mixin. Parents rebuild from the tags on load.
- Seed, epoch, bounds, settings, counts: `<world>/dragonswarm.json`.
- `DragonMixin` cancels vanilla `aiStep` and `tickDeath` for swarm dragons only. `SwarmManager` does movement, contact damage, sub-hitbox positioning, breath, block breaking, growls, death and XP.

## Commands (permission 2)
`/enderdragon spawn|freeze|unfreeze|despawn|status|portal`, `/parentnumber size|group_offset|distance_offset`, `/range center|offset|size`, `/globalrandom [int]`.
The last three are also available as `/enderdragon parentnumber|range|globalrandom` in case another mod owns `/range`.

## Things I could not verify (no Minecraft jars here) — fix on first compile
Each is isolated and commented in the code.
1. `SwarmMod.isSwarm`: `Entity.entityTags()` might be `getTags()`.
2. `SwarmCommands.perm()`: permission API changed in 1.21.11+.
3. `SwarmManager.fireAt`: `DragonFireball` constructor shape. Import path of `DragonFireball` may differ.
4. `SwarmManager.openPortal`: `EndPodiumFeature` API. Test with `/enderdragon portal`.
5. `ServerBossEvent`, `ExperienceOrb`, `hurtServer`, `getEntities(EntityType, Predicate)` signatures.
6. `positionParts`: hitbox offsets are approximate. Turn on F3+B next to a vanilla dragon and tune `PART_OFFSETS` so clicks land. This matters for the mace.
7. Check whether vanilla still drops XP on `die()` for swarm dragons (would double up).

## Test checklist
Follow section 16 of your spec: `/enderdragon status`, Spark, `/tick query` at 10, 50, 150, 300; reload mid-fight; `despawn` gives no XP/kills/portal; Replay test with 10 dragons first.
