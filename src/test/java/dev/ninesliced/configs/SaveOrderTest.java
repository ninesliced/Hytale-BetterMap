package dev.ninesliced.configs;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.AbstractSet;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.stream.Collectors;
import java.util.stream.LongStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(30)
class SaveOrderTest {
    private static final String WORLD = "default";
    private static final Set<Long> OLDER = range(0, 5000);
    private static final Set<Long> NEWER = range(10000, 17000);

    @TempDir
    Path dir;

    private final UUID player = UUID.randomUUID();
    private ExplorationPersistence persistence;

    @BeforeEach
    void setUp() {
        persistence = new ExplorationPersistence(dir);
    }

    @Test
    void newerSaveFinishingDuringOlderSaveWins() throws Exception {
        saveDuring(persistence.beginSave(player, WORLD), OLDER, persistence.beginSave(player, WORLD), NEWER);

        assertOnlySaved(NEWER);
    }

    @Test
    void olderSaveFinishingDuringNewerSaveIsReplaced() throws Exception {
        SaveOrder.Ticket older = persistence.beginSave(player, WORLD);
        saveDuring(persistence.beginSave(player, WORLD), NEWER, older, OLDER);

        assertOnlySaved(NEWER);
    }

    @Test
    void queuedSnapshotIsDroppedAfterNewerSave() throws Exception {
        SaveOrder.Ticket queued = persistence.beginSave(player, WORLD);
        persistence.save("player", WORLD, NEWER, persistence.beginSave(player, WORLD));
        persistence.save("player", WORLD, OLDER, queued);

        assertOnlySaved(NEWER);
    }

    @Test
    void queuedSnapshotDoesNotRecreateFileAfterReset() throws Exception {
        persistence.save("player", WORLD, OLDER, persistence.beginSave(player, WORLD));
        SaveOrder.Ticket queued = persistence.beginSave(player, WORLD);
        assertEquals(1, persistence.clearPlayerData(player));
        persistence.save("player", WORLD, OLDER, queued);
        assertEquals(List.of(), files());

        queued = persistence.beginSave(player, WORLD);
        persistence.clearAllData();
        persistence.save("player", WORLD, OLDER, queued);
        assertEquals(List.of(), files());

        persistence.save("player", WORLD, NEWER, persistence.beginSave(player, WORLD));
        assertOnlySaved(NEWER);
    }

    @Test
    void resettingOnePlayerKeepsQueuedSnapshotOfAnother() throws Exception {
        SaveOrder.Ticket queued = persistence.beginSave(player, WORLD);
        persistence.clearPlayerData(UUID.randomUUID());
        persistence.save("player", WORLD, OLDER, queued);

        assertOnlySaved(OLDER);
    }

    @Test
    void queuedCaveSnapshotIsDroppedAfterNewerSaveAndAfterReset() throws Exception {
        CavePersistence caves = new CavePersistence(dir);
        SaveOrder.Ticket queued = caves.beginSave(player, WORLD);
        caves.save("player", WORLD, NEWER, caves.beginSave(player, WORLD));
        caves.save("player", WORLD, OLDER, queued);
        assertEquals(NEWER, caves.loadAllChunks(WORLD));

        queued = caves.beginSave(player, WORLD);
        assertEquals(1, caves.clearPlayerData(player));
        caves.save("player", WORLD, OLDER, queued);
        assertEquals(List.of(), files());
    }

    @Test
    void finishedSavesAreNotTracked() {
        SaveOrder order = new SaveOrder();
        SaveOrder.Ticket first = order.begin(dir.resolve("a.bin"));
        SaveOrder.Ticket second = order.begin(dir.resolve("a.bin"));
        first.close();
        assertEquals(1, order.trackedFiles());
        second.close();
        assertEquals(0, order.trackedFiles());
    }

    /**
     * Runs the inner save completely while the outer save has written only half of its chunks.
     */
    private void saveDuring(SaveOrder.Ticket outer, Set<Long> outerChunks, SaveOrder.Ticket inner, Set<Long> innerChunks) throws Exception {
        CountDownLatch halfWritten = new CountDownLatch(1);
        CountDownLatch resume = new CountDownLatch(1);
        CompletableFuture<Void> outerSave = CompletableFuture.runAsync(() ->
                persistence.save("player", WORLD, new PausingSet(outerChunks, halfWritten, resume), outer),
                task -> new Thread(task).start());
        try {
            halfWritten.await();
            persistence.save("player", WORLD, innerChunks, inner);
        } finally {
            resume.countDown();
        }
        outerSave.get();
    }

    private void assertOnlySaved(Set<Long> expected) throws IOException {
        Path file = dir.resolve(WORLD).resolve(player + ".bin");
        assertEquals(List.of(file), files());
        ByteBuffer buffer = ByteBuffer.wrap(Files.readAllBytes(file));
        assertEquals(8 + expected.size() * Long.BYTES, buffer.remaining());
        assertEquals(1, buffer.getInt());
        assertEquals(expected.size(), buffer.getInt());
        Set<Long> saved = new HashSet<>();
        while (buffer.hasRemaining()) {
            saved.add(buffer.getLong());
        }
        assertEquals(expected, saved);
    }

    private List<Path> files() throws IOException {
        try (Stream<Path> paths = Files.walk(dir)) {
            return paths.filter(Files::isRegularFile).toList();
        }
    }

    private static Set<Long> range(long from, long to) {
        return LongStream.range(from, to).boxed().collect(Collectors.toSet());
    }

    private static final class PausingSet extends AbstractSet<Long> {
        private final Set<Long> chunks;
        private final CountDownLatch halfWritten;
        private final CountDownLatch resume;

        private PausingSet(Set<Long> chunks, CountDownLatch halfWritten, CountDownLatch resume) {
            this.chunks = chunks;
            this.halfWritten = halfWritten;
            this.resume = resume;
        }

        @Override
        public Iterator<Long> iterator() {
            Iterator<Long> iterator = chunks.iterator();
            return new Iterator<>() {
                private int returned;

                @Override
                public boolean hasNext() {
                    return iterator.hasNext();
                }

                @Override
                public Long next() {
                    if (returned++ == chunks.size() / 2) {
                        halfWritten.countDown();
                        try {
                            resume.await();
                        } catch (InterruptedException e) {
                            throw new IllegalStateException(e);
                        }
                    }
                    return iterator.next();
                }
            };
        }

        @Override
        public int size() {
            return chunks.size();
        }
    }
}
