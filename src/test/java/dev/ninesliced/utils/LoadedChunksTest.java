package dev.ninesliced.utils;

import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.universe.world.WorldMapTracker;
import dev.ninesliced.configs.ModConfig;
import dev.ninesliced.exploration.ExplorationTracker;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import sun.misc.Unsafe;

import java.util.Set;
import java.util.concurrent.locks.ReentrantReadWriteLock;

import static org.junit.jupiter.api.Assertions.*;

class LoadedChunksTest {
    private static final Set<Long> EXPLORED = Set.of(mapChunk(10), mapChunk(12), mapChunk(14));
    private static final long OUTSIDE = mapChunk(500);

    private Player player;
    private WorldMapTracker tracker;
    private ExplorationTracker.PlayerExplorationData data;
    private WorldMapHook.RestrictedSpiralIterator iterator;

    @BeforeEach
    void hookTracker() throws Exception {
        // Reading the player's cave setting needs a data directory.
        ReflectionHelper.setFieldValueRecursive(ModConfig.getInstance(), "caveModeEnabled", false);
        // Neither class can be constructed without a running server.
        player = allocate(Player.class);
        tracker = allocate(WorldMapTracker.class);
        var images = Class.forName("com.hypixel.hytale.server.core.universe.world.WorldMapImageTracker").getDeclaredConstructor();
        images.setAccessible(true);
        set("images", images.newInstance());
        set("loadedLock", new ReentrantReadWriteLock());

        data = ExplorationTracker.getInstance().getOrCreatePlayerData(player);
        data.getExploredChunks().markChunksExplored(Set.of(ChunkUtil.chunkCoordsToIndex(20, 0),
            ChunkUtil.chunkCoordsToIndex(24, 0), ChunkUtil.chunkCoordsToIndex(28, 0)));
        iterator = new WorldMapHook.RestrictedSpiralIterator(data, tracker);
        set("spiralIterator", iterator);
        TrackerImageAccess.loaded(tracker).addAll(EXPLORED);
        TrackerImageAccess.loaded(tracker).add(OUTSIDE);
    }

    @AfterEach
    void restoreGlobals() {
        ReflectionHelper.setFieldValueRecursive(ModConfig.getInstance(), "caveModeEnabled", true);
        ExplorationTracker.getInstance().removePlayerData(player);
    }

    @Test
    void loadedTilesSurviveAResetUntilTheNextMapScan() {
        iterator.init(0, 0, 0, 999);
        iterator.resetState();
        WorldMapHook.updateExplorationState(player, tracker, 0, 0);
        assertEquals(4, TrackerImageAccess.loaded(tracker).size());

        // The player stands still, so only the new target can trigger the unload.
        iterator.init(0, 0, 0, 999);
        WorldMapHook.updateExplorationState(player, tracker, 0, 0);
        assertEquals(EXPLORED, TrackerImageAccess.loaded(tracker));
        assertFalse(data.hasMovedToNewChunk(0, 0));
    }

    @Test
    void movingUnloadsTilesOutsideTheTarget() {
        iterator.init(0, 0, 0, 999);
        WorldMapHook.updateExplorationState(player, tracker, 0, 0);
        assertEquals(EXPLORED, TrackerImageAccess.loaded(tracker));
    }

    private void set(String field, Object value) {
        ReflectionHelper.setFieldValueRecursive(tracker, field, value);
        assertSame(value, ReflectionHelper.getFieldValueRecursive(tracker, field));
    }

    private static <T> T allocate(Class<T> type) throws Exception {
        var unsafe = Unsafe.class.getDeclaredField("theUnsafe");
        unsafe.setAccessible(true);
        return type.cast(((Unsafe) unsafe.get(null)).allocateInstance(type));
    }

    private static long mapChunk(int x) {
        return com.hypixel.hytale.math.util.ChunkUtil.indexChunk(x, 0);
    }
}
