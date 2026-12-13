package dev.ninesliced.utils;

import it.unimi.dsi.fastutil.longs.LongSet;
import com.hypixel.hytale.math.iterator.CircleSpiralIterator;
import com.hypixel.hytale.protocol.packets.worldmap.MapImage;
import com.hypixel.hytale.server.core.asset.type.gameplay.worldmap.UserMapMarkerConfig;
import com.hypixel.hytale.server.core.universe.world.WorldMapTracker;
import com.hypixel.hytale.server.core.universe.world.worldmap.WorldMapManager;
import com.hypixel.hytale.server.core.universe.world.worldmap.WorldMapSettings;
import com.hypixel.hytale.server.core.universe.world.worldmap.markers.MapMarkerTracker;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import static org.junit.jupiter.api.Assertions.*;

/** Checks runtime-only contracts that javac cannot check for BetterMap's reflection hooks. */
class HytaleApiCompatibilityTest {
    @Test
    void trackerAndImageCacheHooksMatchTheServerArtifact() throws Exception {
        field(WorldMapTracker.class, "loadedLock", ReentrantReadWriteLock.class);
        field(WorldMapTracker.class, "spiralIterator", CircleSpiralIterator.class);
        var imageState = WorldMapTracker.class.getDeclaredField("images").getType();
        field(imageState, "loaded", LongSet.class);
        field(imageState, "reloads", LongSet.class);
        field(imageState, "requests", Map.class);
        field(imageState, "discarded", LongSet.class);
        field(imageState, "failures", Map.class);
        field(WorldMapTracker.class, "requestedImages", LongSet.class);
        field(WorldMapTracker.class, "loadingImages", boolean.class);
        field(WorldMapTracker.class, "loadingWorldMap", boolean.class);
        field(WorldMapTracker.class, "sentViewRadius", int.class);
        field(WorldMapTracker.class, "viewRadiusOverride", Integer.class);
        field(WorldMapTracker.class, "updateTimer", float.class);
        field(WorldMapTracker.class, "markerTracker", MapMarkerTracker.class);
        field(MapMarkerTracker.class, "smallMovementsTimer", float.class);
        var cache = WorldMapManager.class.getDeclaredField("imageCache");
        assertTrue(cache.trySetAccessible());
        var snapshot = cache.getType().getDeclaredMethod("snapshot");
        assertTrue(snapshot.trySetAccessible());
        assertTrue(Map.class.isAssignableFrom(snapshot.getReturnType()));
        var entryClass = Class.forName(cache.getType().getName() + "$Entry");
        field(entryClass, "image", MapImage.class);
        assertEquals(WorldMapTracker.class, PlayerRef.class.getMethod("getWorldMapTracker").getReturnType());
        assertEquals(PlayerRef.class, WorldMapTracker.class.getMethod("getPlayerRef").getReturnType());
    }

    @Test
    void settingsHooksRemainWritable() {
        var settings = new WorldMapSettings();
        ReflectionHelper.setFieldValueRecursive(settings, "imageScale", 0.25f);
        assertEquals(0.25f, settings.getImageScale());
        var markers = new UserMapMarkerConfig();
        ReflectionHelper.setFieldValueRecursive(markers, "allowCreatingMarkers", false);
        ReflectionHelper.setFieldValueRecursive(markers, "allowDeleteOtherPlayersSharedMarkers", false);
        ReflectionHelper.setFieldValueRecursive(markers, "maxPersonalMarkersPerPlayer", 30);
        ReflectionHelper.setFieldValueRecursive(markers, "maxSharedMarkersPerPlayer", 40);
        assertFalse(markers.isAllowCreatingMarkers());
        assertFalse(markers.isAllowDeleteOtherPlayersSharedMarkers());
        assertEquals(30, markers.getMaxPersonalMarkersPerPlayer());
        assertEquals(40, markers.getMaxSharedMarkersPerPlayer());
    }

    @Test
    void reapplyingTheSameImageScaleKeepsTheImageCache() {
        var settings = new WorldMapSettings();
        assertTrue(WorldMapHook.applyImageScale(settings, 0.25f));
        assertEquals(0.25f, settings.getImageScale());
        assertFalse(WorldMapHook.applyImageScale(settings, 0.25f));
        assertTrue(WorldMapHook.applyImageScale(settings, 0.5f));
        assertEquals(0.5f, settings.getImageScale());
    }

    private static void field(Class<?> owner, String name, Class<?> type) throws Exception {
        var field = owner.getDeclaredField(name);
        assertTrue(field.trySetAccessible(), owner.getSimpleName() + "." + name);
        assertTrue(type.isAssignableFrom(field.getType()), owner.getSimpleName() + "." + name);
    }
}
