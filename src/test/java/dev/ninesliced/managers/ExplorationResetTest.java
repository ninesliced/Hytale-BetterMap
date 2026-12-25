package dev.ninesliced.managers;

import dev.ninesliced.configs.ExplorationPersistence;
import org.junit.jupiter.api.Test;
import sun.misc.Unsafe;

import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class ExplorationResetTest {
    @Test
    void unionLoadedDuringTheResetIsDropped() throws Exception {
        var constructor = ExplorationManager.class.getDeclaredConstructor();
        constructor.setAccessible(true);
        ExplorationManager manager = constructor.newInstance();
        // The constructor would create the data directory under the working directory.
        var unsafe = Unsafe.class.getDeclaredField("theUnsafe");
        unsafe.setAccessible(true);
        var persistence = (RacingPersistence) ((Unsafe) unsafe.get(null)).allocateInstance(RacingPersistence.class);
        persistence.manager = manager;
        persistence.saved = Set.of(1L, 2L, 3L);
        persistence.loaded = new CountDownLatch(1);
        persistence.deleted = new CountDownLatch(1);
        var field = ExplorationManager.class.getDeclaredField("persistence");
        field.setAccessible(true);
        field.set(manager, persistence);

        assertEquals(1, manager.resetAllMapExploration());

        assertEquals(3, persistence.mapTick.get(10, TimeUnit.SECONDS));
        assertEquals(0, manager.getAllExploredChunks("world").getExploredCount());
    }

    /** Has a map tick read the saved chunks before they are deleted and publish them afterwards. */
    private static class RacingPersistence extends ExplorationPersistence {
        ExplorationManager manager;
        volatile Set<Long> saved;
        CountDownLatch loaded;
        CountDownLatch deleted;
        CompletableFuture<Integer> mapTick;

        @Override
        public int clearAllData() {
            mapTick = CompletableFuture.supplyAsync(() -> manager.getAllExploredChunks("world").getExploredCount());
            await(loaded);
            saved = Set.of();
            deleted.countDown();
            return 1;
        }

        @Override
        public Set<Long> loadAllChunks(String worldName) {
            Set<Long> chunks = saved;
            loaded.countDown();
            await(deleted);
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
