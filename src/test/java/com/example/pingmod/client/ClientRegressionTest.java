package com.example.pingmod.client;

import java.util.Arrays;

import org.junit.jupiter.api.Test;
import org.objenesis.ObjenesisStd;

import static org.junit.jupiter.api.Assertions.*;

class ClientRegressionTest {
    // Load each transformed target under Fabric without starting a game window.
    // This catches invalid mixin signatures even for settings that start disabled.
    @Test
    void clientTargetsLoadWithCarbonHandlers() throws ReflectiveOperationException {
        checkTarget("renderer.LevelRenderer", "beginTerrain", "selectTerrain", "lookupLayer");
        checkTarget("renderer.extract.LevelExtractor", "hideOccludedMobs");
        checkTarget("renderer.blockentity.BlockEntityRenderDispatcher", "hideCoveredBlockEntities");
        checkTarget("particle.SingleQuadParticle", "cullDistantParticles");
        checkTarget("Options$3", "savePreferredDistance");
        checkTarget("gui.screens.options.VideoSettingsScreen", "addPerformanceOptions");
        checkTarget("gui.screens.options.OptionsSubScreen", "getList");
    }

    private static void checkTarget(String name, String... handlers) throws ReflectiveOperationException {
        var target = Class.forName("net.minecraft.client." + name, false, ClientRegressionTest.class.getClassLoader());
        var methods = target.getDeclaredMethods();
        for (String handler : handlers) {
            assertTrue(Arrays.stream(methods).anyMatch(m -> m.getName().contains("pingmod$" + handler)),
                    name + " missing " + handler);
        }
    }

    @Test
    void fractionalScrollLeavesBothEndsOfSettingsList() throws ReflectiveOperationException {
        var menu = new ObjenesisStd().newInstance(CoveredBlocksScreen.class);
        set(menu, "descX", 140);
        set(menu, "doneY", 240);
        set(menu, "row", 20);
        set(menu, "maxScroll", 100);
        var offset = CoveredBlocksScreen.class.getDeclaredField("scrollOffset");
        offset.setAccessible(true);
        for (int start : new int[]{0, 100}) {
            offset.setInt(menu, start);
            double delta = start == 0 ? -0.00625 : 0.00625;
            for (int i = 0; i < 8; i++) assertTrue(menu.mouseScrolled(60, 60, 0, delta));
            assertEquals(start == 0 ? 2 : 98, offset.getInt(menu));
        }
    }

    private static void set(CoveredBlocksScreen menu, String name, int value) throws ReflectiveOperationException {
        var field = CoveredBlocksScreen.class.getDeclaredField(name);
        field.setAccessible(true);
        field.setInt(menu, value);
    }
}
