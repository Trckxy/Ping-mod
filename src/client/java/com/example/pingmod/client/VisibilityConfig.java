package com.example.pingmod.client;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Properties;

import com.example.pingmod.PingMod;
import net.minecraft.client.Minecraft;
import net.fabricmc.loader.api.FabricLoader;

public final class VisibilityConfig {
    private static final String LEGACY_KEY = "hide-covered-blocks";
    private static final String SIX_FACE_KEY = "six-face-block-check";
    private static final String BLOCK_ENTITY_KEY = "block-entity-culling";
    private static final String CAMERA_KEY = "camera-block-culling";
    private static final String MOB_KEY = "mob-occlusion";

    private static final boolean SODIUM = FabricLoader.getInstance().isModLoaded("sodium");
    // Keep the menu preference separate from what chunk workers can see.
    private static final int SIX_FACE = 1;
    private static final int LEAVES = 2;
    private static final int BLOCK_ENTITIES = 4;
    private static final int CAMERA = 16;
    private static final int MOBS = 8;
    private static final long SAVE_DELAY_NANOS = 1_000_000_000L;
    private static final long REBUILD_DELAY_NANOS = 200_000_000L;
    private static volatile int appliedFlags;
    private static boolean rebuildPending;
    private static long rebuildDeadline;
    private static SectionRefresh sectionRefresh;
    private static boolean sixFaceBlockCheckEnabled;
    private static volatile boolean blockEntityCullingEnabled = false;
    private static volatile boolean mobOcclusionEnabled = false;
    private static volatile boolean cameraBlockCullingEnabled;
    private static boolean leafCullingEnabled;
    private static Path configPath;
    private static int savedFlags;
    private static boolean pendingSave;
    private static long saveDeadline;

    // Preserve the stored six-face preference even when Sodium disables it at runtime.
    private static int preferenceFlags() {
        return (sixFaceBlockCheckEnabled ? SIX_FACE : 0) | (leafCullingEnabled ? LEAVES : 0)
            | (blockEntityCullingEnabled ? BLOCK_ENTITIES : 0) | (mobOcclusionEnabled ? MOBS : 0)
            | (cameraBlockCullingEnabled ? CAMERA : 0);
    }

    private static void scheduleSave() {
        pendingSave = configPath != null && preferenceFlags() != savedFlags;
        if (pendingSave) saveDeadline = System.nanoTime() + SAVE_DELAY_NANOS;
    }

    public static void flushPendingSave(boolean force) {
        if (pendingSave && (force || System.nanoTime() - saveDeadline >= 0)) save();
    }

    private VisibilityConfig() {}

    public static void load(Minecraft client) {
        configPath = client.gameDirectory.toPath().resolve("config").resolve("pingmod.properties");
        pendingSave = false;
        Properties settings = ConfigFiles.loadVisibility(configPath);
        String legacy = settings.getProperty(LEGACY_KEY, "false");
        sixFaceBlockCheckEnabled = Boolean.parseBoolean(settings.getProperty(SIX_FACE_KEY, legacy));
        blockEntityCullingEnabled = Boolean.parseBoolean(settings.getProperty(BLOCK_ENTITY_KEY, legacy));
        leafCullingEnabled = Boolean.parseBoolean(settings.getProperty("leaf-culling", "false"));
        cameraBlockCullingEnabled = Boolean.parseBoolean(settings.getProperty(CAMERA_KEY, "false"));
        mobOcclusionEnabled = Boolean.parseBoolean(settings.getProperty(MOB_KEY, "false"));
        savedFlags = preferenceFlags();
        applyRenderSettings(client);
    }

    public static boolean areCompileOptimizationsEnabled() { return (appliedFlags & SIX_FACE) != 0; }
    public static boolean shouldCullLeaves() { return (appliedFlags & LEAVES) != 0; }
    public static boolean isSixFaceAvailable() { return !SODIUM; }
    public static boolean isSixFaceBlockCheckEnabled() { return !SODIUM && sixFaceBlockCheckEnabled; }
    public static boolean isBlockEntityCullingEnabled() { return blockEntityCullingEnabled; }
    public static boolean isMobOcclusionEnabled() { return mobOcclusionEnabled; }

    public static boolean isCameraBlockCullingEnabled() { return !SODIUM && cameraBlockCullingEnabled; }

    public static void setCameraBlockCullingEnabled(boolean value) {
        if (!SODIUM && cameraBlockCullingEnabled != value) {
            cameraBlockCullingEnabled = value;
            scheduleSave();
        }
    }

    // Compatibility aliases for older menu/integration code.
    public static boolean isLeafCullingEnabled() { return leafCullingEnabled; }
    public static void setLeafCullingEnabled(boolean value) {
        if (leafCullingEnabled != value) {
            leafCullingEnabled = value;
            scheduleRebuild();
            scheduleSave();
        }
    }

    public static void setSixFaceBlockCheckEnabled(boolean value) {
        if (!SODIUM && sixFaceBlockCheckEnabled != value) {
            sixFaceBlockCheckEnabled = value;
            scheduleRebuild();
            scheduleSave();
        }
    }
    public static void setBlockEntityCullingEnabled(boolean value) {
        if (blockEntityCullingEnabled != value) { blockEntityCullingEnabled = value; scheduleSave(); }
    }
    public static void setMobOcclusionEnabled(boolean value) {
        if (mobOcclusionEnabled == value) return;
        if (value) MobOcclusionCheck.onReenabled();
        mobOcclusionEnabled = value;
        scheduleSave();
    }

    private static int renderFlags() {
        return (isSixFaceBlockCheckEnabled() ? SIX_FACE : 0) | (leafCullingEnabled ? LEAVES : 0);
    }

    private static void scheduleRebuild() {
        if (renderFlags() == appliedFlags) {
            rebuildPending = false;
            return;
        }
        Minecraft client = Minecraft.getInstance();
        if (client.level == null) {
            applyRenderSettings(client);
            return;
        }
        rebuildPending = true;
        rebuildDeadline = System.nanoTime() + REBUILD_DELAY_NANOS;
    }

    public static void cancelSectionRefresh() {
        sectionRefresh = null;
    }

    public static void flushPendingRebuild(Minecraft client, boolean force) {
        if (rebuildPending) {
            // Pause the old scan while the user is changing settings. If the
            // final flags are unchanged, resume it at the same section.
            if (!force && client.level != null && System.nanoTime() - rebuildDeadline < 0) return;
            applyRenderSettings(client);
        }
        // Screen removal can fire multiple times per tick. Only the tick
        // callback spends the refresh budget.
        if (!force && sectionRefresh != null) {
            try {
                if (sectionRefresh.advance(client)) sectionRefresh = null;
            } catch (RuntimeException | IncompatibleClassChangeError failure) {
                PingMod.LOGGER.warn("Section scan failed. Requesting a terrain refresh.", failure);
                refreshTerrain(client);
            }
        }
    }

    private static void applyRenderSettings(Minecraft client) {
        rebuildPending = false;
        int flags = renderFlags();
        int changed = flags ^ appliedFlags;
        if (changed == 0) return;
        appliedFlags = flags;
        if (client.level == null) {
            sectionRefresh = null;
            return;
        }

        // Sodium owns its terrain updates. For vanilla, preserve the current
        // view and spread only the affected mesh rebuilds across client ticks.
        if (!SODIUM) {
            try {
                boolean solids = (changed & SIX_FACE) != 0;
                boolean leaves = (changed & LEAVES) != 0 && client.options.cutoutLeaves().get();
                if (!solids && !leaves) return;
                var view = client.levelRenderer.viewArea();
                if (view != null && view.getCameraSectionPos() != null) {
                    sectionRefresh = new SectionRefresh(view, solids, leaves, sectionRefresh);
                    return;
                }
            } catch (RuntimeException | IncompatibleClassChangeError failure) {
                PingMod.LOGGER.warn("Could not start section scan. Requesting a terrain refresh.", failure);
            }
        }
        refreshTerrain(client);
    }

    private static void refreshTerrain(Minecraft client) {
        // A world can disappear while the options screen is closing. Drop
        // the scan before calling the renderer, including on failure.
        sectionRefresh = null;
        if (client.level == null || client.levelExtractor == null) return;
        try {
            client.levelExtractor.allChanged();
        } catch (RuntimeException | IncompatibleClassChangeError failure) {
            PingMod.LOGGER.warn("Terrain refresh failed. Settings will apply as sections rebuild.", failure);
        }
    }

    private static void merge(Properties properties, String key, int bit, int flags) {
        // A retry may now see valid settings that were unreadable at startup.
        if (((flags ^ savedFlags) & bit) != 0 || !properties.containsKey(key)) {
            properties.setProperty(key, Boolean.toString((flags & bit) != 0));
        }
    }

    private static void save() {
        if (configPath == null) return;
        try {
            Properties properties = ConfigFiles.readVisibility(configPath, true);
            properties.remove(LEGACY_KEY);
            int flags = preferenceFlags();
            merge(properties, "leaf-culling", LEAVES, flags);
            merge(properties, SIX_FACE_KEY, SIX_FACE, flags);
            merge(properties, BLOCK_ENTITY_KEY, BLOCK_ENTITIES, flags);
            merge(properties, CAMERA_KEY, CAMERA, flags);
            merge(properties, MOB_KEY, MOBS, flags);
            ConfigFiles.save(configPath, properties, "Ping Mod client settings");
            savedFlags = flags;
            pendingSave = false;
        } catch (IOException exception) {
            pendingSave = true;
            saveDeadline = System.nanoTime() + 5_000_000_000L;
            PingMod.LOGGER.warn("Could not save Ping Mod settings; will retry in five seconds.", exception);
        }
    }
}
