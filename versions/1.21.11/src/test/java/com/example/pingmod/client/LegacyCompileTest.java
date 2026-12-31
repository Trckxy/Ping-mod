package com.example.pingmod.client;

import java.util.Arrays;

import net.minecraft.client.renderer.chunk.RenderSectionRegion;
import net.minecraft.client.renderer.chunk.SectionCompiler;
import net.minecraft.core.SectionPos;
import org.junit.jupiter.api.Test;
import org.objenesis.ObjenesisStd;

import static org.junit.jupiter.api.Assertions.*;

class LegacyCompileTest {
    @Test
    void compilerLoadsAndReleasesCacheOnFailure() throws ReflectiveOperationException {
        var methods = SectionCompiler.class.getDeclaredMethods();
        for (String name : new String[]{"compile", "reusePrefetchedBlockState", "avoidCoveredModelCollection"}) {
            assertTrue(Arrays.stream(methods).anyMatch(m -> m.getName().contains("pingmod$" + name)), name);
        }
        var objects = new ObjenesisStd();
        var compiler = objects.newInstance(SectionCompiler.class);
        var region = objects.newInstance(RenderSectionRegion.class);
        var section = SectionPos.of(-5, 0, 9);
        // Missing builders force an early exit. A later job on this worker
        // must not retain a reference to the failed job's world.
        assertThrows(RuntimeException.class, () -> compiler.compile(section, region, null, null));
        assertNull(currentRegion());
    }

    @Test
    void nestedCompilesRestoreOuterRegionEvenWhenDisabled() throws ReflectiveOperationException {
        var objects = new ObjenesisStd();
        var outer = objects.newInstance(RenderSectionRegion.class);
        var inner = objects.newInstance(RenderSectionRegion.class);
        var section = SectionPos.of(-5, 0, 9);
        VisibilityConfig.beginCompile(outer, section, true, true);
        try {
            for (int mask = 0; mask < 4; mask++) {
                VisibilityConfig.beginCompile(inner, section, (mask & 1) != 0, (mask & 2) != 0);
                try {
                    assertNotSame(outer, currentRegion());
                } finally {
                    VisibilityConfig.endCompile();
                }
                assertSame(outer, currentRegion());
            }
        } finally {
            VisibilityConfig.endCompile();
        }
        assertNull(currentRegion());
    }

    @Test
    void failedNestedCheckOnlyDisablesThatSection() throws ReflectiveOperationException {
        var objects = new ObjenesisStd();
        var outer = objects.newInstance(RenderSectionRegion.class);
        var inner = objects.newInstance(RenderSectionRegion.class);
        var section = SectionPos.of(0, 0, 0);
        VisibilityConfig.beginCompile(outer, section, true, true);
        try {
            VisibilityConfig.beginCompile(inner, section, true, true);
            try {
                VisibilityConfig.skipCurrentCompileChecks();
                assertFalse(VisibilityConfig.isCurrentBlockCovered());
                assertSame(inner, currentRegion());
            } finally {
                VisibilityConfig.endCompile();
            }
            assertSame(outer, currentRegion());
        } finally {
            VisibilityConfig.endCompile();
        }
        assertNull(currentRegion());
    }

    private static Object currentRegion() throws ReflectiveOperationException {
        var field = VisibilityConfig.class.getDeclaredField("COMPILE_CACHE");
        field.setAccessible(true);
        Object cache = ((ThreadLocal<?>) field.get(null)).get();
        if (cache == null) return null;
        var region = cache.getClass().getDeclaredField("region");
        region.setAccessible(true);
        return region.get(cache);
    }
}
