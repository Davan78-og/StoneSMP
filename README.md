# StoneSMP 2.0

StoneSMP 2.0 source project for Paper 26.3 / Java 25.

## Build

Run `gradle build` with Java 25 and Gradle 9.1 or newer. The JAR is written to `build/libs/`.

## Dungeon setup

1. Install the JAR on the Paper server and restart.
2. An operator stands at the desired boss-room centre and runs `/dungeon build <boss>` for each of `butcher`, `giant`, `knight`, `witch`, `phantom`, and `god`.
3. Each dungeon is unique and can only be built once. Its entrance is 60 blocks behind the boss-room centre.
4. An operator runs `/dungeon key`, then right-clicks the relevant dungeon entrance with the Dungeon Master Key. The dungeon becomes public to all players.
5. The five lower bosses each drop one unique Heart Piece. Place all five at the lodestone altar in the God dungeon to awaken THE GOD.

The dungeons contain persistent named captives, multi-room corridors, loot chests and occasional intentionally empty chests. Captive mobs do not naturally despawn and are not automatically respawned if defeated.

## Resource pack

Use the generated `StoneSMP-ResourcePack.zip` from the GitHub Actions build artifact, or zip the contents of the `resource-pack/` folder. Host it at a direct HTTPS URL, then set `resource-pack.url` and `resource-pack.sha1` in `plugins/StoneSMP/config.yml`. The plugin sends the pack when players join. Players must accept it to see the custom item textures.

The resource pack uses legacy CustomModelData overrides. Confirm that the exact Minecraft client version used with Paper 26.3 accepts this pack format. Custom inventory textures are included; custom entity meshes are not. Bosses and captives currently use scaled/equipped vanilla entity models with custom names, particles and abilities.

## Important limitation

The additional structures and dungeon systems are implemented in the plugin. True custom biome terrain generation is not included in this build: it needs a version-matched world-generation datapack or a compatible custom world generator. Do not advertise the six biome concepts as generated biomes until that is installed and tested.
