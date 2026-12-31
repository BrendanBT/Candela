# Candela

A graphics engine for Minecraft: Java Edition 26.4.1 on Fabric. It draws on the game's own Vulkan device and offers
raster lighting, ray-traced global illumination and path tracing, with simulated weather, clouds and sea.

**This is a work in progress.** The `main` branch is a test build. Parts of it have not finished their checks yet, so
expect faults. There are no released downloads here yet: to try it, build it from this source.

## What you need

- Minecraft: Java Edition **26.4.1** with **Fabric Loader 0.20.1** or newer
- **Java 25** (to build and to run)
- A graphics card and driver with Vulkan. Ray tracing and path tracing need a card that supports Vulkan ray tracing;
  without one the raster renderer is used.
- No other mod is required. The Fabric API modules Candela uses travel inside its jar.

## Install

1. Install a JDK 25 and make sure `java -version` shows 25.
2. Get this source: `git clone https://github.com/BrendanBT/Candela.git`, or download it as a ZIP and unpack it.
3. In that folder run `gradlew.bat build` on Windows, or `./gradlew build` on Linux and macOS.
   The first build downloads Minecraft and Fabric and takes a few minutes.
4. The mod is then at `build/libs/candela-0.1.0+26.4.1.jar`.
5. Install Fabric Loader for Minecraft 26.4.1 (the installer is at https://fabricmc.net/use/installer/).
6. Copy the jar into the `mods` folder of that game profile (by default `.minecraft/mods`) and start the game with
   the Fabric profile.

For the Modrinth App, `gradlew.bat modrinthPack` writes a self-contained pack (`.mrpack`) to `build/modrinth/`, which
the app can import as a file.

Candela's settings open from the game's Options and Video Settings screens through the button "Candela Lighting...".
Remove the jar from `mods` to uninstall.

## Optional: DLSS, FSR and XeSS

The mod builds and runs without them and then uses its own upscaler. The vendor libraries are not in this repository.
If you have downloaded the SDKs yourself, put them in `%USERPROFILE%/.candela-vendor` (folders `dlss`, `fsr`, `xess`),
build the small bridge in `native/` with CMake, and place the resulting DLLs under `.candela-vendor/natives` and
`.candela-vendor/bridge/Release`. The Gradle build picks them up from there. This part is Windows only.

## AI disclaimer

Most of the code in this repository was written by AI coding assistants (Anthropic's Claude) under the direction of
the author, who plans the work, plays the builds and decides what is kept. It has been tested by automated checks and
by play, but it has not been reviewed line by line by a human. Use it at your own risk; see the licence for the terms.

## Licence and notices

Apache License 2.0, see `LICENSE`. Candela is not an official Minecraft product and is not approved by or associated
with Mojang or Microsoft.
