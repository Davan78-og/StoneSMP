# KinetixSMP 2.3.1 — Source Project

This is the source-code project for the single-plugin KinetixSMP Paper plugin.

## Included
- Java source files under `src/main/java/`
- `plugin.yml` and `config.yml`
- Gradle build configuration
- GitHub Actions workflow to compile the plugin JAR

## Not included
- No resource packs or textures
- No prebuilt JAR

## Build on GitHub
1. Upload the **contents** of this folder to the root of your GitHub repository (keep the `.github` folder).
2. Commit the changes.
3. Open the repository's **Actions** tab and wait for the build.
4. If it succeeds, open the run and download the `KinetixSMP-2.3.1-Paper-26.2.build.122-stable` artifact.
5. Extract the artifact ZIP to get the plugin JAR.

## Build locally
Requires JDK 25 and Gradle. Run `gradle clean build` from this folder. The JAR will be in `build/libs/`.

## Important
A successful build only confirms that the source compiles. Test the plugin on a separate/backup Paper server before installing it on your main Kinetix SMP world. Back up your world first.
