package dev.ninesliced.configs;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

class DamagedSaveTest {
    private static final String WORLD = "default";

    @TempDir
    Path dir;

    private final UUID player = UUID.randomUUID();
    private Path worldDir;
    private Path file;
    private ExplorationPersistence persistence;

    @BeforeEach
    void setUp() throws IOException {
        worldDir = Files.createDirectory(dir.resolve(WORLD));
        file = worldDir.resolve(player + ".bin");
        persistence = new ExplorationPersistence(dir);
    }

    @Test
    void recoveredChunksSurviveRestartWithoutSave() throws IOException {
        byte[] damaged = writeDamaged(file, 1);

        assertEquals(Set.of(10L, 20L), persistence.readChunks(player, WORLD));

        assertEquals(Set.of(10L, 20L), new ExplorationPersistence(dir).readChunks(player, WORLD));
        assertArrayEquals(damaged, Files.readAllBytes(onlyCorruptFile()));
    }

    @Test
    void recoveredCaveChunksSurviveRestartWithoutSave() throws IOException {
        byte[] damaged = writeDamaged(worldDir.resolve("cave-" + player + ".bin"), 2);

        assertEquals(Set.of(10L, 20L), new CavePersistence(dir).readChunks(player, WORLD));

        assertEquals(Set.of(10L, 20L), new CavePersistence(dir).readChunks(player, WORLD));
        assertArrayEquals(damaged, Files.readAllBytes(onlyCorruptFile()));
    }

    @Test
    void failedReadRefusesSavesUntilLoadSucceeds() throws IOException {
        persistence.save("player", player, WORLD, Set.of(1L, 2L, 3L));
        byte[] original = Files.readAllBytes(file);
        failRead(file, () -> persistence.readChunks(player, WORLD));

        persistence.save("player", player, WORLD, Set.of(4L));
        assertArrayEquals(original, Files.readAllBytes(file));

        UUID other = UUID.randomUUID();
        persistence.save("other", other, WORLD, Set.of(5L));
        assertEquals(Set.of(5L), persistence.readChunks(other, WORLD));

        assertEquals(Set.of(1L, 2L, 3L), persistence.readChunks(player, WORLD));
        persistence.save("player", player, WORLD, Set.of(1L, 2L, 3L, 4L));
        assertEquals(Set.of(1L, 2L, 3L, 4L), persistence.readChunks(player, WORLD));
    }

    @Test
    void failedCaveReadRefusesSaves() throws IOException {
        CavePersistence caves = new CavePersistence(dir);
        Path caveFile = worldDir.resolve("cave-" + player + ".bin");
        caves.save("player", player, WORLD, Set.of(1L, 2L, 3L));
        byte[] original = Files.readAllBytes(caveFile);
        failRead(caveFile, () -> caves.readChunks(player, WORLD));

        caves.save("player", player, WORLD, Set.of(4L));

        assertArrayEquals(original, Files.readAllBytes(caveFile));
    }

    @Test
    void failedQuarantineRefusesSaves() throws IOException {
        byte[] damaged = writeDamaged(file, 1);
        assertTrue(worldDir.toFile().setWritable(false));
        try {
            assumeFalse(Files.isWritable(worldDir), "directory permissions are not enforced");
            loadIgnoringFailure();
        } finally {
            assertTrue(worldDir.toFile().setWritable(true));
        }

        persistence.save("player", player, WORLD, Set.of(4L));

        assertArrayEquals(damaged, Files.readAllBytes(file));
    }

    @Test
    void resetAndLeaveAllowSavesAgain() throws IOException {
        persistence.save("player", player, WORLD, Set.of(1L));

        failRead(file, () -> persistence.readChunks(player, WORLD));
        persistence.clearPlayerData(player);
        persistence.save("player", player, WORLD, Set.of(2L));
        assertEquals(Set.of(2L), persistence.loadAllChunks(WORLD));

        failRead(file, () -> persistence.readChunks(player, WORLD));
        persistence.clearAllData();
        persistence.save("player", player, WORLD, Set.of(3L));
        assertEquals(Set.of(3L), persistence.loadAllChunks(WORLD));

        failRead(file, () -> persistence.readChunks(player, WORLD));
        persistence.allowSaves(player);
        persistence.save("player", player, WORLD, Set.of(3L, 4L));
        assertEquals(Set.of(3L, 4L), persistence.loadAllChunks(WORLD));
    }

    private void loadIgnoringFailure() {
        try {
            persistence.readChunks(player, WORLD);
        } catch (IOException ignored) {
        }
    }

    /**
     * Makes one read fail with an I/O error by having a directory in place of the file, then puts the file back.
     */
    private void failRead(Path target, ThrowingLoad load) throws IOException {
        Path original = target.resolveSibling("original");
        Files.move(target, original);
        Files.createDirectory(target);
        assertThrows(IOException.class, load::run);
        Files.delete(target);
        Files.move(original, target);
    }

    private static byte[] writeDamaged(Path target, int version) throws IOException {
        byte[] bytes = ByteBuffer.allocate(8 + 2 * Long.BYTES + 3).putInt(version).putInt(3).putLong(10L).putLong(20L).array();
        return Files.readAllBytes(Files.write(target, bytes));
    }

    private Path onlyCorruptFile() throws IOException {
        try (Stream<Path> files = Files.list(worldDir)) {
            List<Path> corrupt = files.filter(path -> path.toString().endsWith(".corrupt")).toList();
            assertEquals(1, corrupt.size());
            return corrupt.get(0);
        }
    }

    private interface ThrowingLoad {
        void run() throws IOException;
    }
}
