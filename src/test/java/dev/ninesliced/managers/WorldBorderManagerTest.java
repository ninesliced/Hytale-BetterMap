package dev.ninesliced.managers;

import com.hypixel.hytale.protocol.packets.worldmap.MapChunk;
import com.hypixel.hytale.protocol.packets.worldmap.MapImage;
import dev.ninesliced.configs.ModConfig;
import dev.ninesliced.utils.MapImageCompat;
import dev.ninesliced.utils.ReflectionHelper;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.lang.ref.WeakReference;

import static org.junit.jupiter.api.Assertions.*;

class WorldBorderManagerTest {
    @Test
    @SuppressWarnings("unchecked")
    void rendersBorderFromTheNewNativeCacheSnapshotWithoutTouchingPendingTiles() throws Exception {
        var cacheType = Class.forName("com.hypixel.hytale.server.core.universe.world.worldmap.WorldMapImageCache");
        var constructor = cacheType.getDeclaredConstructor();
        constructor.setAccessible(true);
        var cache = constructor.newInstance();
        var entryConstructor = Class.forName(cacheType.getName() + "$Entry").getDeclaredConstructor(long.class);
        entryConstructor.setAccessible(true);
        var entries = (Long2ObjectMap<Object>) ReflectionHelper.getFieldValueRecursive(cache, "entries");
        var ready = entryConstructor.newInstance(0L);
        MapImage image = MapImageCompat.fromRawPixels(32, 32, new int[32 * 32]);
        ReflectionHelper.setFieldValueRecursive(ready, "image", image);
        entries.put(0L, ready);
        entries.put(1L, entryConstructor.newInstance(1L)); // Pending image must stay out of the snapshot.
        var snapshot = (Long2ObjectMap<?>) ReflectionHelper.invokeMethod(cache, "snapshot", new Class<?>[0], new Object[0]);
        assertNotNull(snapshot);
        assertEquals(1, snapshot.size());

        var config = ModConfig.getInstance();
        boolean enabled = config.isWorldBorderEnabled();
        int radius = config.getWorldBorderRadius();
        try {
            ReflectionHelper.setFieldValueRecursive(config, "worldBorderEnabled", true);
            ReflectionHelper.setFieldValueRecursive(config, "worldBorderRadius", 16);
            var processed = new HashMap<Long, WeakReference<MapImage>>();
            var resend = new ArrayList<MapChunk>();
            WorldBorderManager.getInstance().processImageCache(snapshot, processed, resend);
            assertTrue(processed.containsKey(0L));
            assertEquals(1, resend.size());
            assertSame(image, resend.getFirst().image);
            assertTrue(Arrays.stream(MapImageCompat.unpackPixels(image)).anyMatch(pixel -> pixel == 0xFF0000FF));
            WorldBorderManager.getInstance().processImageCache(snapshot, processed, resend);
            assertEquals(1, resend.size());
            MapImage regenerated = MapImageCompat.fromRawPixels(32, 32, new int[32 * 32]);
            ReflectionHelper.setFieldValueRecursive(ready, "image", regenerated);
            WorldBorderManager.getInstance().processImageCache(snapshot, processed, resend);
            assertEquals(2, resend.size());
            assertSame(regenerated, resend.getLast().image);
            assertTrue(Arrays.stream(MapImageCompat.unpackPixels(regenerated)).anyMatch(pixel -> pixel == 0xFF0000FF));
        } finally {
            ReflectionHelper.setFieldValueRecursive(config, "worldBorderEnabled", enabled);
            ReflectionHelper.setFieldValueRecursive(config, "worldBorderRadius", radius);
        }
    }
}
