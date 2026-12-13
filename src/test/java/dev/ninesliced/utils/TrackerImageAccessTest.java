package dev.ninesliced.utils;

import com.hypixel.hytale.protocol.packets.worldmap.MapImage;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongFunction;
import com.hypixel.hytale.math.iterator.CircleSpiralIterator;
import com.hypixel.hytale.server.core.universe.world.WorldMapTracker;
import dev.ninesliced.exploration.ExplorationTracker;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class TrackerImageAccessTest {
    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void nativeScannerResumesTheExploredOnlyIteratorAndHonorsCaveSuppression() throws Exception {
        var data = new ExplorationTracker.PlayerExplorationData(null);
        data.getExploredChunks().markChunksExplored(Set.of(
            ChunkUtil.chunkCoordsToIndex(20, 0), ChunkUtil.chunkCoordsToIndex(22, 0),
            ChunkUtil.chunkCoordsToIndex(24, 0)));
        var iterator = new WorldMapHook.RestrictedSpiralIterator(data, null);
        iterator.init(0, 0, 0, 999);
        var targets = Set.copyOf(iterator.getTargetMapChunks());
        assertEquals(3, targets.size());
        assertFalse(targets.contains(0L)); // Empty bounds must not reveal an unexplored origin tile.

        Object images = newImageState();
        var deliveryType = Class.forName(images.getClass().getName() + "$ImageDelivery");
        var resultType = Class.forName(images.getClass().getName() + "$DeliveryResult");
        Object sent = Enum.valueOf((Class<? extends Enum>) resultType, "SENT");
        var delivered = new ArrayList<Long>();
        var delivery = Proxy.newProxyInstance(deliveryType.getClassLoader(), new Class<?>[]{deliveryType},
            (proxy, method, args) -> { delivered.add((long) args[0]); return sent; });
        var scan = WorldMapTracker.class.getDeclaredMethod("scanImages", CircleSpiralIterator.class,
            images.getClass(), int.class, LongFunction.class, deliveryType);
        scan.setAccessible(true);
        LongFunction<CompletableFuture<MapImage>> render = ignored -> CompletableFuture.completedFuture(image());
        scan.invoke(null, iterator, images, 1, render, delivery);
        assertEquals(1, delivered.size());
        scan.invoke(null, iterator, images, 2, render, delivery);
        assertEquals(3, delivered.size());
        assertEquals(targets, Set.copyOf(delivered));

        iterator.init(0, 0, 0, 999);
        iterator.setCaveModeActive(true);
        scan.invoke(null, iterator, newImageState(), 20, render, delivery);
        assertEquals(3, delivered.size());
    }

    @Test
    void exploredBoundaryTilesAreIncludedInTheScan() {
        var data = new ExplorationTracker.PlayerExplorationData(null);
        data.getMapExpansion().updateBoundaries(0, 0, 0);
        var iterator = new WorldMapHook.RestrictedSpiralIterator(data, null);
        iterator.init(0, 0, 0, 999);
        assertTrue(iterator.hasNext());
        assertEquals(0L, iterator.next());
        assertFalse(iterator.hasNext());
    }

    @Test
    void chunksExploredWithoutMovingAreRankedByDistance() {
        var data = new ExplorationTracker.PlayerExplorationData(null);
        var explored = data.getExploredChunks();
        explored.markChunksExplored(Set.of(ChunkUtil.chunkCoordsToIndex(20, 0), ChunkUtil.chunkCoordsToIndex(24, 0)));
        var iterator = new WorldMapHook.RestrictedSpiralIterator(data, null);
        iterator.init(0, 0, 0, 999);
        assertEquals(List.of(mapChunk(10), mapChunk(12)), iterator.getTargetMapChunks());

        explored.markChunkExplored(ChunkUtil.chunkCoordsToIndex(4, 0));
        explored.markChunkExplored(ChunkUtil.chunkCoordsToIndex(16, 0));
        iterator.init(1, 0, 0, 999);
        assertEquals(List.of(mapChunk(2), mapChunk(8), mapChunk(10), mapChunk(12)), iterator.getTargetMapChunks());

        explored.clear();
        explored.markChunkExplored(ChunkUtil.chunkCoordsToIndex(40, 0));
        iterator.init(1, 0, 0, 999);
        assertEquals(List.of(mapChunk(20)), iterator.getTargetMapChunks());
    }

    @Test
    void caveDeliverySupersedesAPendingNativeSurfaceReload() throws Exception {
        Object images = newImageState();
        long index = 17L;
        var future = new CompletableFuture<MapImage>();
        var reload = images.getClass().getDeclaredMethod("reload", it.unimi.dsi.fastutil.longs.LongSet.class);
        reload.setAccessible(true);
        reload.invoke(images, it.unimi.dsi.fastutil.longs.LongSet.of(index));
        assertNull(poll(images, index, future));

        TrackerImageAccess.markLoadedState(images, index);
        assertTrue(flag(images, "isLoaded", index));
        assertFalse(flag(images, "hasRequest", index));
        assertFalse(flag(images, "isReloadPending", index));

        // A surface render finishing later must not replace the cave image on the next native tick.
        future.complete(image());
        var deliveryType = Class.forName(images.getClass().getName() + "$ImageDelivery");
        var deliveries = new AtomicInteger();
        var delivery = Proxy.newProxyInstance(deliveryType.getClassLoader(), new Class<?>[]{deliveryType},
            (proxy, method, args) -> { deliveries.incrementAndGet(); return null; });
        var process = images.getClass().getDeclaredMethod("processReadyImages", deliveryType);
        process.setAccessible(true);
        process.invoke(images, delivery);
        assertEquals(0, deliveries.get());
        assertTrue(flag(images, "isLoaded", index));
    }

    @Test
    void forgettingAnImageResetsNativeFailureSuppressionForTheNextVisit() throws Exception {
        Object images = newImageState();
        long index = 23L;
        for (int attempt = 0; attempt < 3; attempt++) {
            assertNull(poll(images, index, CompletableFuture.failedFuture(new IllegalStateException("render failed"))));
        }
        assertTrue(flag(images, "isSettled", index)); // Native retry limit discards the tile.

        TrackerImageAccess.forgetState(images, index);
        assertFalse(flag(images, "isTracked", index));
        var replacement = image();
        assertSame(replacement, poll(images, index, CompletableFuture.completedFuture(replacement)));
        TrackerImageAccess.markLoadedState(images, index);
        TrackerImageAccess.forgetState(images, index);
        assertFalse(flag(images, "isTracked", index));
    }

    private static Object newImageState() throws Exception {
        var type = Class.forName("com.hypixel.hytale.server.core.universe.world.WorldMapImageTracker");
        var constructor = type.getDeclaredConstructor();
        constructor.setAccessible(true);
        return constructor.newInstance();
    }

    private static boolean flag(Object images, String name, long index) throws Exception {
        var method = images.getClass().getDeclaredMethod(name, long.class);
        method.setAccessible(true);
        return (boolean) method.invoke(images, index);
    }

    private static Object poll(Object images, long index, CompletableFuture<MapImage> future) throws Exception {
        var method = images.getClass().getDeclaredMethod("pollImage", long.class, LongFunction.class);
        method.setAccessible(true);
        return method.invoke(images, index, (LongFunction<CompletableFuture<MapImage>>) ignored -> future);
    }

    private static MapImage image() {
        return MapImageCompat.fromRawPixels(1, 1, new int[]{0x123456FF});
    }

    private static long mapChunk(int x) {
        return com.hypixel.hytale.math.util.ChunkUtil.indexChunk(x, 0);
    }
}
