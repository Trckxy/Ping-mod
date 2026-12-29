package com.example.pingmod.client;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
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
        Properties settings = read(configPath, true);
        if (settings == null) settings = read(backupPath(), false);
        if (settings == null) settings = new Properties();
        String legacy = settings.getProperty(LEGACY_KEY, "false");
        sixFaceBlockCheckEnabled = Boolean.parseBoolean(settings.getProperty(SIX_FACE_KEY, legacy));
        blockEntityCullingEnabled = Boolean.parseBoolean(settings.getProperty(BLOCK_ENTITY_KEY, legacy));
        leafCullingEnabled = Boolean.parseBoolean(settings.getProperty("leaf-culling", "false"));
        cameraBlockCullingEnabled = Boolean.parseBoolean(settings.getProperty(CAMERA_KEY, "false"));
        mobOcclusionEnabled = Boolean.parseBoolean(settings.getProperty(MOB_KEY, "false"));
        savedFlags = preferenceFlags();
        applyRenderSettings(client);
    }

    private static Properties read(Path source, boolean recoverKeys) {
        if (Files.notExists(source)) return null;
        try (InputStream input = Files.newInputStream(source)) {
            Properties settings = new Properties();
            settings.load(input);
            // The combined toggle only belongs to files from before the split.
            // Check before recovery so a broken modern value cannot revive it.
            boolean hasSixFace = settings.containsKey(SIX_FACE_KEY);
            boolean hasBlockEntity = settings.containsKey(BLOCK_ENTITY_KEY);
            if (hasSixFace || hasBlockEntity) settings.remove(LEGACY_KEY);
            Properties backup = null;
            boolean recognized = false;
            for (String key : new String[]{LEGACY_KEY, SIX_FACE_KEY, BLOCK_ENTITY_KEY, MOB_KEY, CAMERA_KEY, "leaf-culling"}) {
                String value = settings.getProperty(key);
                if (value == null) continue;
                value = value.trim();
                if ("true".equalsIgnoreCase(value) || "false".equalsIgnoreCase(value)) {
                    settings.setProperty(key, value);
                    recognized = true;
                    continue;
                }
                // Only the primary load can recover individual toggles. Never
                // promote a partially damaged file to the known-good backup.
                if (!recoverKeys) throw new IllegalArgumentException("Invalid boolean for " + key);
                PingMod.LOGGER.warn("Invalid value for {} in {}. Recovering this setting.", key, source);
                if (backup == null) {
                    backup = read(backupPath(), false);
                    if (backup == null) backup = new Properties();
                }
                settings.remove(key);
                String previous = backup.getProperty(key);
                if (previous != null) settings.setProperty(key, previous);
            }
            if (!recognized && backup != null) return backup;
            if (!recognized) throw new IllegalArgumentException("No visibility settings found");
            // A pre-split backup can restore the pair if both entries were damaged.
            if (hasSixFace && hasBlockEntity && !settings.containsKey(SIX_FACE_KEY)
                    && !settings.containsKey(BLOCK_ENTITY_KEY) && backup != null && backup.containsKey(LEGACY_KEY)) {
                settings.setProperty(LEGACY_KEY, backup.getProperty(LEGACY_KEY));
            }
            return settings;
        } catch (IOException | IllegalArgumentException exception) {
            PingMod.LOGGER.warn("Could not read Ping Mod settings from {}.", source, exception);
            return null;
        }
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
        if (mobOcclusionEnabled != value) { mobOcclusionEnabled = value; scheduleSave(); }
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
            } catch (RuntimeException exception) {
                sectionRefresh = null;
                PingMod.LOGGER.warn("Could not refresh changed sections. Rebuilding terrain.", exception);
                client.levelExtractor.allChanged();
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
            boolean solids = (changed & SIX_FACE) != 0;
            boolean leaves = (changed & LEAVES) != 0 && client.options.cutoutLeaves().get();
            if (!solids && !leaves) return;
            var view = client.levelRenderer.viewArea();
            if (view != null && view.getCameraSectionPos() != null) {
                sectionRefresh = new SectionRefresh(view, solids, leaves, sectionRefresh);
                return;
            }
        }
        sectionRefresh = null;
        client.levelExtractor.allChanged();
    }

    private static Path backupPath() {
        return configPath.resolveSibling(configPath.getFileName() + ".bak");
    }

    private static void save() {
        if (configPath == null) return;
        // Back up only a valid file. A blocked backup must not block the primary save.
        Properties previous = read(configPath, false);
        if (previous != null) {
            try {
                ConfigFiles.save(backupPath(), previous, "Ping Mod backup");
            } catch (IOException exception) {
                PingMod.LOGGER.warn("Could not back up Ping Mod settings.", exception);
            }
        }
        // Both releases share this file. Keep keys owned by the other version.
        Properties properties = previous != null ? previous : new Properties();
        properties.remove(LEGACY_KEY);
        properties.setProperty("leaf-culling", Boolean.toString(leafCullingEnabled));
        properties.setProperty(SIX_FACE_KEY, Boolean.toString(sixFaceBlockCheckEnabled));
        properties.setProperty(BLOCK_ENTITY_KEY, Boolean.toString(blockEntityCullingEnabled));
        properties.setProperty(CAMERA_KEY, Boolean.toString(cameraBlockCullingEnabled));
        properties.setProperty(MOB_KEY, Boolean.toString(mobOcclusionEnabled));
        try {
            ConfigFiles.save(configPath, properties, "Ping Mod client settings");
            savedFlags = preferenceFlags();
            pendingSave = false;
        } catch (IOException exception) {
            pendingSave = true;
            saveDeadline = System.nanoTime() + 5_000_000_000L;
            PingMod.LOGGER.warn("Could not save Ping Mod settings; will retry in five seconds.", exception);
        }
    }
}
