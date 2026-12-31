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

There is no ready-made download yet, so you build the mod once on your own computer. It takes three steps.

**1. Install Java 25.** Any JDK 25 works, for example Eclipse Temurin 25 from https://adoptium.net.

**2. Get this source and build it.**
- Click the green **Code** button on GitHub, choose **Download ZIP**, and unpack it.
- On Windows: double-click **`build.bat`** in the unpacked folder.
  On Linux and macOS: open a terminal in the folder and run `./gradlew build`.
- The first build downloads Minecraft and Fabric and takes a few minutes.

When it is done there is a new folder called **`builds`** with two files:

| File | What it is |
|---|---|
| `candela-0.1.0+26.4.1.jar` | The mod itself. This is the file you put in the game's `mods` folder. |
| `candela-0.1.0+26.4.1.mrpack` | The same mod as a pack for the Modrinth App. |

**3. Put it in the game.** Pick one:
- **Modrinth App:** import `candela-0.1.0+26.4.1.mrpack` as a file. The app sets up Minecraft 26.4.1 and Fabric for you.
- **By hand:** install Fabric Loader for Minecraft 26.4.1 (the installer is at https://fabricmc.net/use/installer/),
  copy `candela-0.1.0+26.4.1.jar` into that profile's `mods` folder (by default `.minecraft/mods`), and start the game
  with the Fabric profile.

If `build.bat` says the build failed, the usual cause is that Java 25 is not installed or an older Java is found first.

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
