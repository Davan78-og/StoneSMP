# Kinetix SMP 2.3.1 — Single Plugin

This is the combined Kinetix SMP plugin. It builds **one JAR** containing the Infinity Stones, stone wheel and abilities, custom relics, ruins, dungeons, bosses, Heart Pieces and boss effects.

## Build with GitHub Actions
1. Upload the contents of this folder to the root of your GitHub repository (replace the old split-plugin project files).
2. Commit and push to the `main` branch.
3. Open **Actions** and wait for the `Build Kinetix SMP` workflow.
4. Download the artifact named `KinetixSMP-2.3.1-Paper-...`. It contains one `KinetixSMP-2.3.1.jar` file.

The workflow builds against Paper API 26.2 and 26.3 using Java 25.

## Install
- Back up your world first.
- Remove the old StoneSMP, KinetixStones and KinetixDungeons JARs from the server's `plugins` folder.
- Put **only** `KinetixSMP-2.3.1.jar` in `plugins` and restart the server.
- Test on a copy/staging server before using it on your main world.
- Keep the matching resource pack for your Minecraft client version separate; the resource pack is not a plugin JAR.

## Commands
- `/stone <player> <space|time|power|mind|reality|soul|none|spin>`
- `/relic <player> <item>`
- `/ruin <type>`
- `/dungeon <key|build|locate> [boss]`

Admin commands require operator permission through `kinetixsmp.admin`.

## Honest test status
The source has been consolidated into one Gradle project and the archive structure has been checked. It has **not** been compiled or tested on a live Paper server in this environment. A successful GitHub Actions build is still required before installation.
