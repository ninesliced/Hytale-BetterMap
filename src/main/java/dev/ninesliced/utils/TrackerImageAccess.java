package dev.ninesliced.utils;

import com.hypixel.hytale.protocol.packets.worldmap.MapImage;
import com.hypixel.hytale.server.core.universe.world.WorldMapTracker;
import it.unimi.dsi.fastutil.longs.Long2IntMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;

import java.util.concurrent.CompletableFuture;

/** Access to the image state moved into WorldMapImageTracker in 0.8. Call mutations under loadedLock. */
public final class TrackerImageAccess {
    private TrackerImageAccess() {}

    static Object state(WorldMapTracker tracker) {
        return ReflectionHelper.getFieldValueRecursive(tracker, "images");
    }

    public static Object getField(WorldMapTracker tracker, String name) {
        Object images = state(tracker);
        if (images == null) throw new IllegalStateException("WorldMapTracker image state is unavailable");
        return ReflectionHelper.getFieldValueRecursive(images, name);
    }

    public static LongSet loaded(WorldMapTracker tracker) {
        return (LongSet) getField(tracker, "loaded");
    }

    public static LongSet reloads(WorldMapTracker tracker) {
        return (LongSet) getField(tracker, "reloads");
    }

    @SuppressWarnings("unchecked")
    public static Long2ObjectMap<CompletableFuture<MapImage>> requests(WorldMapTracker tracker) {
        return (Long2ObjectMap<CompletableFuture<MapImage>>) getField(tracker, "requests");
    }

    /** A cave image replaces the surface image and must not be overwritten by a pending surface render. */
    public static void markLoaded(WorldMapTracker tracker, long index) {
        markLoadedState(state(tracker), index);
        publishRequests(tracker);
    }

    public static void forget(WorldMapTracker tracker, long index) {
        forgetState(state(tracker), index);
        publishRequests(tracker);
    }

    static void markLoadedState(Object images, long index) {
        forgetState(images, index);
        ((LongSet) ReflectionHelper.getFieldValueRecursive(images, "loaded")).add(index);
    }

    static void forgetState(Object images, long index) {
        ((LongSet) ReflectionHelper.getFieldValueRecursive(images, "loaded")).remove(index);
        ((LongSet) ReflectionHelper.getFieldValueRecursive(images, "reloads")).remove(index);
        ((Long2ObjectMap<?>) ReflectionHelper.getFieldValueRecursive(images, "requests")).remove(index);
        ((LongSet) ReflectionHelper.getFieldValueRecursive(images, "discarded")).remove(index);
        ((Long2IntMap) ReflectionHelper.getFieldValueRecursive(images, "failures")).remove(index);
    }

    public static void clearPending(WorldMapTracker tracker) {
        reloads(tracker).clear();
        requests(tracker).clear();
        publishRequests(tracker);
    }

    public static void publishRequests(WorldMapTracker tracker) {
        ReflectionHelper.setFieldValueRecursive(tracker, "requestedImages", new LongOpenHashSet(requests(tracker).keySet()));
    }

    /** The native 0.8 scanner resumes across ticks; exploration changes must restart that scan. */
    public static void restartScan(WorldMapTracker tracker) {
        ReflectionHelper.setFieldValueRecursive(tracker, "loadingImages", false);
        ReflectionHelper.setFieldValueRecursive(tracker, "loadingWorldMap", false);
        ReflectionHelper.setFieldValueRecursive(tracker, "sentViewRadius", 0);
        ReflectionHelper.setFieldValueRecursive(tracker, "updateTimer", 0.0f);
    }
}
