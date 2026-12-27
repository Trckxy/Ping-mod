package com.example.pingmod.client;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.particle.SingleQuadParticle;

public final class ParticleCullingConfig {
    private static final String ENABLED_KEY = "cull-distant-particles";
    private static final String DISTANCE_KEY = "particle-distance-chunks";
    private static int distanceChunks = 6;
    private static volatile double distanceSquared = 9216.0;

    private static volatile boolean enabled = false;
    private static Path configPath;
    private static boolean pendingSave;
    private static long saveDeadline;

    public static void flushPendingSave(boolean force) {
        if (pendingSave && (force || System.nanoTime() - saveDeadline >= 0)) save();
    }

    private ParticleCullingConfig() {
    }

    public static void load(Minecraft client) {
        enabled = false;
        pendingSave = false;
        applyDistance(6);
        configPath = client.gameDirectory.toPath().resolve("config").resolve("pingmod-particles.properties");
        if (!Files.exists(configPath)) {
            return;
        }

        Properties properties = new Properties();
        try (InputStream input = Files.newInputStream(configPath)) {
            properties.load(input);
            enabled = Boolean.parseBoolean(properties.getProperty(ENABLED_KEY, "false").trim());
            try { applyDistance(Integer.parseInt(properties.getProperty(DISTANCE_KEY, "6").trim())); }
            catch (NumberFormatException ignored) { applyDistance(6); }
        } catch (IOException | IllegalArgumentException exception) {
            enabled = false;
        }
    }

    public static boolean isEnabled() {
        return enabled;
    }

    public static void setEnabled(boolean value) {
        if (enabled == value) {
            return;
        }
        enabled = value;
        save();
    }

    public static int getDistanceChunks() { return distanceChunks; }

    private static void applyDistance(int value) {
        applyClampedDistance(Math.max(1, Math.min(128, value)));
    }

    private static void applyClampedDistance(int value) {
        distanceChunks = value;
        double blocks = distanceChunks * 16.0;
        distanceSquared = blocks * blocks;
    }

    public static void setDistanceChunks(int value) {
        int clamped = Math.max(1, Math.min(128, value));
        if (distanceChunks == clamped) return;
        applyClampedDistance(clamped);
        pendingSave = true;
        saveDeadline = System.nanoTime() + 1_000_000_000L;
    }

    // The render camera can move independently of the player, even between ticks.
    public static boolean shouldCull(SingleQuadParticle particle, Camera camera) {
        return enabled && camera.isInitialized()
            && particle.getBoundingBox().distanceToSqr(camera.position()) > distanceSquared;
    }

    private static void save() {
        if (configPath == null) {
            return;
        }

        Properties properties = new Properties();
        properties.setProperty(ENABLED_KEY, Boolean.toString(enabled));
        properties.setProperty(DISTANCE_KEY, Integer.toString(distanceChunks));

        try {
            ConfigFiles.save(configPath, properties, "Ping Mod particle settings");
            pendingSave = false;
        } catch (IOException exception) {
            pendingSave = true;
            saveDeadline = System.nanoTime() + 5_000_000_000L;
        }
    }
}
