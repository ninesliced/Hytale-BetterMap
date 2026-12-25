package dev.ninesliced.managers;

import dev.ninesliced.configs.ExplorationPersistence;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import sun.misc.Unsafe;

import java.nio.file.Path;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class ExplorationResetTest {
    @Test
    void unionLoadedDuringTheResetIsDropped(@TempDir Path directory) throws Exception {
        var constructor = ExplorationManager.class.getDeclaredConstructor();
        constructor.setAccessible(true);
        ExplorationManager manager = constructor.newInstance();
        // The constructor would create the data directory under the working directory.
        var unsafe = Unsafe.class.getDeclaredField("theUnsafe");
        unsafe.setAccessible(true);
        var persistence = (RacingPersistence) ((Unsafe) unsafe.get(null)).allocateInstance(RacingPersistence.class);
        set(ExplorationPersistence.class, persistence, "storageDir", directory);
        set(ExplorationManager.class, manager, "persistence", persistence);
        persistence.manager = manager;
        persistence.save("player", new UUID(0, 1), "world", Set.of(1L, 2L, 3L));

        assertEquals(1, manager.resetAllMapExploration());

        persistence.mapTick.get(10, TimeUnit.SECONDS);
        assertEquals(3, persistence.loadedChunks);
        assertEquals(0, manager.getAllExploredChunks("world").getExploredCount());
    }

    private static void set(Class<?> type, Object target, String field, Object value) throws Exception {
        var declared = type.getDeclaredField(field);
        declared.setAccessible(true);
        declared.set(target, value);
    }

    /** Has a map tick read the old files before they are deleted and publish them afterwards. */
    private static class RacingPersistence extends ExplorationPersistence {
        ExplorationManager manager;
        CompletableFuture<?> mapTick;
        volatile int loadedChunks;
        CountDownLatch loaded;
        CountDownLatch deleted;

        @Override
        public int clearAllData() {
            loaded = new CountDownLatch(1);
            deleted = new CountDownLatch(1);
            mapTick = CompletableFuture.runAsync(() -> manager.getAllExploredChunks("world"));
            await(loaded);
            int files = super.clearAllData();
            deleted.countDown();
            return files;
        }

        @Override
        public Set<Long> loadAllChunks(String worldName) {
            Set<Long> chunks = super.loadAllChunks(worldName);
            if (deleted != null && deleted.getCount() > 0) {
                loadedChunks = chunks.size();
                loaded.countDown();
                await(deleted);
            }
            return chunks;
        }

        private static void await(CountDownLatch latch) {
            try {
                assertTrue(latch.await(10, TimeUnit.SECONDS));
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }
    }
}
