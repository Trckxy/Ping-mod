package com.example.pingmod.client;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Properties;

import com.example.pingmod.PingMod;

final class ConfigFiles {
    private ConfigFiles() {}

    // Both Minecraft versions share pingmod.properties. Validate both sets
    // before rotating the backup, and leave unrelated keys untouched.
    private static final String[] VISIBILITY_KEYS = {
        "hide-covered-blocks", "six-face-block-check", "block-entity-culling",
        "mob-occlusion", "leaf-culling", "camera-block-culling", "section-render-cache"
    };

    static Properties loadVisibility(Path path) {
        try {
            return readVisibility(path, false);
        } catch (IOException failure) {
            PingMod.LOGGER.warn("Could not read visibility settings from {}.", path, failure);
            return readBackup(path.resolveSibling(path.getFileName() + ".bak"));
        }
    }

    // Do not replace an existing file when a temporary read error prevented
    // us from merging settings owned by another version.
    static Properties readVisibility(Path path, boolean beforeSave) throws IOException {
        Path backup = path.resolveSibling(path.getFileName() + ".bak");
        Properties values = read(path);
        if (values == null) return readBackup(backup);
        boolean valid = false;
        Properties previous = null;
        for (String key : VISIBILITY_KEYS) {
            String value = values.getProperty(key);
            if (value == null) continue;
            if (normalize(values, key, value)) {
                valid = true;
                continue;
            }
            PingMod.LOGGER.warn("Recovering invalid {} in {}.", key, path);
            if (previous == null) previous = readBackup(backup);
            values.remove(key);
            String saved = previous.getProperty(key);
            if (saved == null && ("six-face-block-check".equals(key) || "block-entity-culling".equals(key))) {
                saved = previous.getProperty("hide-covered-blocks");
            }
            if (saved != null) values.setProperty(key, saved);
        }
        if (!valid) {
            if (previous == null) previous = readBackup(backup);
            // Keep unknown primary keys even when all known settings were lost.
            for (String key : VISIBILITY_KEYS) values.remove(key);
            previous.putAll(values);
            return previous;
        }
        if (previous == null && beforeSave) {
            try {
                save(backup, values, "Ping Mod backup");
            } catch (IOException exception) {
                PingMod.LOGGER.warn("Could not back up Ping Mod settings.", exception);
            }
        }
        return values;
    }

    private static Properties readBackup(Path path) {
        Properties values;
        try {
            values = read(path);
        } catch (IOException failure) {
            PingMod.LOGGER.warn("Could not read visibility settings backup from {}.", path, failure);
            return new Properties();
        }
        if (values == null) return new Properties();
        for (String key : VISIBILITY_KEYS) {
            String value = values.getProperty(key);
            if (value != null && !normalize(values, key, value)) values.remove(key);
        }
        return values;
    }

    private static boolean normalize(Properties values, String key, String value) {
        value = value.trim();
        if (!"true".equalsIgnoreCase(value) && !"false".equalsIgnoreCase(value)) return false;
        values.setProperty(key, value);
        return true;
    }

    private static void removeObsoleteKey(Properties values) {
        if (values.containsKey("six-face-block-check") || values.containsKey("block-entity-culling")) {
            values.remove("hide-covered-blocks");
        }
    }

    private static Properties read(Path path) throws IOException {
        try (var input = Files.newInputStream(path)) {
            Properties values = new Properties();
            values.load(input);
            removeObsoleteKey(values);
            return values;
        } catch (java.nio.file.NoSuchFileException missing) {
            return null;
        } catch (SecurityException | UnsupportedOperationException failure) {
            throw new IOException("Could not open " + path, failure);
        } catch (IllegalArgumentException exception) {
            PingMod.LOGGER.warn("Could not read Ping Mod settings from {}.", path, exception);
            return null;
        }
    }

    static void save(Path path, Properties values, String comment) throws IOException {
        try {
            writeAtomically(path, values, comment);
        } catch (SecurityException | UnsupportedOperationException failure) {
            // Read-only providers can throw an unchecked exception. Let the
            // normal failed-save handler keep settings in memory.
            throw new IOException("Could not write " + path, failure);
        }
    }

    private static void writeAtomically(Path path, Properties values, String comment) throws IOException {
        Files.createDirectories(path.getParent());
        Path temp = Files.createTempFile(path.getParent(), path.getFileName().toString(), ".tmp");
        try {
            try (var output = Files.newOutputStream(temp)) {
                values.store(output, comment);
            }
            try {
                Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException unsupported) {
                Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
