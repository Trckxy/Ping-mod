package com.example.pingmod.client;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

import com.example.pingmod.PingMod;
import net.minecraft.client.Minecraft;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.world.phys.AABB;

public final class ParticleCullingConfig {
    private static final String ENABLED_KEY = "cull-distant-particles";
    private static final double MAX_RENDER_DISTANCE = 96.0;
    private static final double MAX_RENDER_DISTANCE_SQUARED = MAX_RENDER_DISTANCE * MAX_RENDER_DISTANCE;

    // Keep the user's preference separate from the render-thread fallback.
    private static volatile boolean enabled;
    private static volatile boolean active;
    private static volatile PlayerPosition playerPosition;
    private static Path configPath;
    private static final Properties settings = new Properties();

    private ParticleCullingConfig() {
    }

    public static void load(Minecraft client) {
        active = enabled = false;
        playerPosition = null;
        settings.clear();
        configPath = client.gameDirectory.toPath().resolve("config").resolve("pingmod-particles.properties");
        if (!Files.exists(configPath)) {
            return;
        }

        try (InputStream input = Files.newInputStream(configPath)) {
            settings.load(input);
            enabled = Boolean.parseBoolean(settings.getProperty(ENABLED_KEY, "false").trim());
        } catch (IOException | IllegalArgumentException exception) {
            settings.clear();
            PingMod.LOGGER.warn("Could not load particle settings.", exception);
        }
        active = enabled;
    }

    private static synchronized void pauseCulling(Throwable cause) {
        if (!active) return;
        active = false;
        PingMod.LOGGER.warn("Particle check failed. Rendering particles normally until toggled off and on.", cause);
    }

    public static boolean isEnabled() {
        return enabled;
    }

    public static void setEnabled(boolean value) {
        if (enabled == value) {
            return;
        }
        playerPosition = null;
        active = enabled = value;
        save();
    }

    /** Refreshes player coordinates once per client tick for the particle hot path. */
    public static void updatePlayerPosition(Minecraft client) {
        if (!active || client.player == null) {
            playerPosition = null;
            return;
        }
        try {
            playerPosition = new PlayerPosition(client.player.getX(), client.player.getY(), client.player.getZ());
        } catch (RuntimeException | IncompatibleClassChangeError failure) {
            playerPosition = null;
            pauseCulling(failure);
        }
    }

    public static boolean shouldCull(SingleQuadParticle particle) {
        if (!active) return false;
        PlayerPosition position = playerPosition;
        if (position == null) return false;
        try {
            AABB bounds = particle.getBoundingBox();
            double dx = position.x < bounds.minX ? bounds.minX - position.x
                : position.x > bounds.maxX ? position.x - bounds.maxX : 0.0;
            double dy = position.y < bounds.minY ? bounds.minY - position.y
                : position.y > bounds.maxY ? position.y - bounds.maxY : 0.0;
            double dz = position.z < bounds.minZ ? bounds.minZ - position.z
                : position.z > bounds.maxZ ? position.z - bounds.maxZ : 0.0;

            return dx * dx + dy * dy + dz * dz > MAX_RENDER_DISTANCE_SQUARED;
        } catch (RuntimeException | IncompatibleClassChangeError failure) {
            pauseCulling(failure);
            return false;
        }
    }

    private record PlayerPosition(double x, double y, double z) {
    }

    private static void save() {
        if (configPath == null) {
            return;
        }

        // Preserve the particle distance configured in 26.3.
        settings.setProperty(ENABLED_KEY, Boolean.toString(enabled));
        try {
            ConfigFiles.save(configPath, settings, "Ping Mod particle settings");
        } catch (IOException exception) {
            PingMod.LOGGER.warn("Could not save particle settings.", exception);
        }
    }
}
