package com.example.pingmod.client;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

import com.example.pingmod.PingMod;
import net.minecraft.client.Minecraft;

/** Heap usage reporting and optional adaptive render distance. */
public final class MemoryConfig {
    private static boolean adaptiveRenderDistanceEnabled;
    private static boolean paused;
    private static long nextCheckNanos;
    private static int lowMemoryChecks;
    private static int preferredRenderDistance = -1;
    private static int lastAppliedRenderDistance = -1;
    private static Path configPath;
    private static boolean pendingSave;
    private static long saveDeadline;
    private static boolean savedEnabled;

    private MemoryConfig() {}

    public static void load(Minecraft client) {
        pendingSave = false;
        paused = false;
        Path configDir = client.gameDirectory.toPath().resolve("config");
        configPath = configDir.resolve("pingmod-memory.properties");
        adaptiveRenderDistanceEnabled = false;
        try (var input = Files.newInputStream(configPath)) {
            Properties properties = new Properties();
            properties.load(input);
            adaptiveRenderDistanceEnabled = Boolean.parseBoolean(properties.getProperty("adaptive-render-distance", "false").trim());
        } catch (java.nio.file.NoSuchFileException missing) {
            // Defaults need no file until the user makes a change.
        } catch (IOException | IllegalArgumentException | SecurityException | UnsupportedOperationException exception) {
            PingMod.LOGGER.warn("Could not read Ping Mod memory settings.", exception);
        }
        savedEnabled = adaptiveRenderDistanceEnabled;
    }

    public static long getUsedHeapMb() {
        Runtime runtime = Runtime.getRuntime();
        return Math.max(0L, (runtime.totalMemory() - runtime.freeMemory()) / (1024L * 1024L));
    }

    public static long getMaxHeapMb() {
        return Math.max(1L, Runtime.getRuntime().maxMemory() / (1024L * 1024L));
    }

    public static int getHeapUsagePercent() {
        return (int) Math.min(100L, getUsedHeapMb() * 100L / getMaxHeapMb());
    }

    public static boolean isAdaptiveRenderDistanceEnabled() {
        return adaptiveRenderDistanceEnabled;
    }

    public static void setAdaptiveRenderDistanceEnabled(boolean value) {
        if (adaptiveRenderDistanceEnabled != value) {
            adaptiveRenderDistanceEnabled = value;
            paused = false;
            nextCheckNanos = 0L;
            lowMemoryChecks = 0;
            if (!value && lastAppliedRenderDistance >= 0) {
                restorePreferredRenderDistance(Minecraft.getInstance());
            }
            pendingSave = configPath != null && value != savedEnabled;
            if (pendingSave) saveDeadline = System.nanoTime() + 1_000_000_000L;
        }
    }

    /** Optional heap-pressure safeguard; it never resizes the Java heap. */
    public static void updateAdaptiveRenderDistance(Minecraft client) {
        if (paused) return;
        if (!adaptiveRenderDistanceEnabled || client.player == null || client.level == null) {
            // Restore the user's preferred distance when the feature is disabled
            // OR when they leave a world. Do not leave the reduced distance active
            // on the title screen or carry it into the next world.
            if (lastAppliedRenderDistance >= 0) {
                restorePreferredRenderDistance(client);
            }
            return;
        }
        long now = System.nanoTime();
        if (lastAppliedRenderDistance >= 0 && now - nextCheckNanos < 0) return;
        nextCheckNanos = now + 10_000_000_000L;

        try {
            sampleDistance(client);
        } catch (RuntimeException | IncompatibleClassChangeError failure) {
            pause(failure);
            restorePreferredRenderDistance(client);
        }
    }

    private static void sampleDistance(Minecraft client) {
        int current = client.options.renderDistance().get();
        if (current != lastAppliedRenderDistance) {
            boolean manualChange = lastAppliedRenderDistance >= 0;
            preferredRenderDistance = current;
            lastAppliedRenderDistance = current;
            lowMemoryChecks = 0;
            // Give a new manual choice a full sampling interval before adjusting it.
            if (manualChange) return;
        }

        int next = current;
        int usage = getHeapUsagePercent();
        if (usage >= 85) {
            lowMemoryChecks = 0;
            next = Math.min(current, Math.max(2, preferredRenderDistance - 2));
        } else if (usage < 65 && current < preferredRenderDistance) {
            // Require three consecutive low-pressure samples before restoring chunks.
            if (++lowMemoryChecks >= 3) {
                next = Math.min(preferredRenderDistance, current + 1);
                lowMemoryChecks = 0;
            }
        } else {
            lowMemoryChecks = 0;
        }

        if (next != current) {
            lastAppliedRenderDistance = next;
            try {
                client.options.renderDistance().set(next);
            } catch (RuntimeException | IncompatibleClassChangeError failure) {
                // Some option handlers throw before applying the change, others
                // after. Preserve the previous reduced value in the first case.
                if (client.options.renderDistance().get() == current) lastAppliedRenderDistance = current;
                throw failure;
            }
            client.options.broadcastOptions();
        }
    }

    // Preserve manual changes, including ones made between memory samples.
    public static int distanceForSave(int current) {
        return preferredRenderDistance >= 2 && current == lastAppliedRenderDistance
            ? preferredRenderDistance : current;
    }

    public static void restorePreferredRenderDistance(Minecraft client) {
        boolean notify = false;
        try {
            if (preferredRenderDistance >= 2 && preferredRenderDistance != lastAppliedRenderDistance
                    && client.options.renderDistance().get() == lastAppliedRenderDistance) {
                client.options.renderDistance().set(preferredRenderDistance);
                notify = true;
            }
        } catch (RuntimeException | IncompatibleClassChangeError failure) {
            // A settings callback can throw after the new value took effect.
            // Keep the save override only if the reduced value could still be live.
            pause(failure);
            try {
                if (client.options.renderDistance().get() == lastAppliedRenderDistance) return;
            } catch (RuntimeException | IncompatibleClassChangeError unavailable) {
                return;
            }
        }
        // Local restoration is complete. A disconnected server must not leave
        // an old override that later rewrites the user's manual selection.
        preferredRenderDistance = -1;
        lastAppliedRenderDistance = -1;
        nextCheckNanos = 0L;
        lowMemoryChecks = 0;
        if (notify) {
            try {
                client.options.broadcastOptions();
            } catch (RuntimeException | IncompatibleClassChangeError failure) {
                pause(failure);
            }
        }
    }

    private static void pause(Throwable failure) {
        if (paused) return;
        paused = true;
        PingMod.LOGGER.warn("Automatic render distance paused after an option update failed.", failure);
    }

    public static void flushPendingSave(boolean force) {
        if (pendingSave && (force || System.nanoTime() - saveDeadline >= 0)) save();
    }

    private static void save() {
        try {
            Properties properties = new Properties();
            properties.setProperty("adaptive-render-distance", Boolean.toString(adaptiveRenderDistanceEnabled));
            ConfigFiles.save(configPath, properties, "Ping Mod memory settings");
            savedEnabled = adaptiveRenderDistanceEnabled;
            pendingSave = false;
        } catch (IOException exception) {
            pendingSave = true;
            saveDeadline = System.nanoTime() + 5_000_000_000L;
            PingMod.LOGGER.warn("Could not save Ping Mod memory settings. Retrying in five seconds.", exception);
        }
    }
}
