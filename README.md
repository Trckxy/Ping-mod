# Carbon 2.0

Carbon is a Fabric client mod for Minecraft. It skips rendering work on hidden blocks, block entities, mobs and distant particles. The main build targets **Minecraft 26.3**. There is a separate build for **1.21.11**.

## Install

1. Choose the JAR that matches your Minecraft version. Install Fabric Loader and the matching Fabric API.
2. Close Minecraft. Replace any previous Carbon or Ping Mod JAR in your instance's `mods` folder. Keep only one copy. Carbon keeps the `pingmod` ID and existing configuration files.
3. Start Minecraft and select **Carbon** on the title screen. Choose which optimizations to enable. Carbon's culling switches start off on a fresh install.

| Minecraft | JAR | Java | Fabric Loader used for builds | Fabric API used for builds |
| --- | --- | --- | --- | --- |
| 26.3 | `ping-mod-26.3-2.0+26.3.jar` | 25 | 0.20.1 | 0.170.0+26.3 |
| 1.21.11 | `ping-mod-1.21.11-2.0+1.21.11.jar` | 21 | 0.20.1 | 0.141.6+1.21.11 |

## Minecraft 26.3

Use **Carbon** for the full settings screen. Rendering options are also available in **Options → Video Settings**. Sodium users can open the Carbon page in Sodium's settings.

| Setting | What it does |
| --- | --- |
| Six-Face Block Check | Skips a solid block model when all six neighbors are solid. Glass and leaves leave an opening. |
| Camera Block Culling | Skips drawing terrain sections hidden behind nearby solid terrain. Experimental. |
| Leaf Culling | Hides shared faces between adjacent leaves. Opaque leaves already hide those faces. |
| Block Entity Culling | Skips fully enclosed block entities. Keeps breaking overlays visible. |
| Mob Occlusion | Checks stationary mobs against solid blocks from the camera. Spectators keep seeing mobs. |
| Cull distant particles | Skips distant single-quad particles while simulation continues. The default cutoff is 6 chunks (96 blocks). Set 1–128 chunks in vanilla Video Settings. |
| Automatic Render Distance | Samples heap usage every 10 seconds. At 85% or higher, targets two chunks below your preferred distance, with a minimum of two. Restores one chunk after three consecutive samples below 65%. Off by default. |

With Sodium installed, Carbon disables Six-Face Block Check and Camera Block Culling. It keeps your preferences for when you remove Sodium.

The 26.3 JAR bundles Lithium 0.26.4. The **Entity Optimizations** switch controls Lithium's AI group. Restart Minecraft after changing it. Carbon uses Minecraft's selected graphics backend. Vulkan compatibility still needs in-game testing.

## Minecraft 1.21.11

The separate build offers Section Render Cache, Six-Face Block Check, Block Entity Culling, Mob Occlusion and a fixed 96-block particle cutoff measured from the player. It bundles Lithium, Cloth Config and ImmediatelyFast. The 26.3 settings table applies only to 26.3.

## Settings and troubleshooting

- `config/pingmod.properties` holds visibility settings. Both builds share it. Carbon uses the `.bak` copy to recover damaged settings when possible.
- `config/pingmod-particles.properties` holds the particle switch and the 26.3 distance preference.
- `config/pingmod-memory.properties` holds the 26.3 automatic render distance switch.
- `config/lithium.properties` holds Lithium settings.

If geometry disappears, disable Camera Block Culling first on 26.3. Then try Six-Face Block Check and Leaf Culling separately. For a stutter comparison, repeat the same route after chunks finish loading. Keep render distance and other mods fixed. Compare the 1% and 0.1% low FPS across several runs.

## Build from source

Use Gradle 9.8.2, as in GitHub Actions. For 26.3, run `gradle build` from the repository root with JDK 25. The output is in `build/libs/`. The 1.21.11 project lives under `versions/1.21.11/`. Use the gameplay JAR listed above and skip the sources JAR.
