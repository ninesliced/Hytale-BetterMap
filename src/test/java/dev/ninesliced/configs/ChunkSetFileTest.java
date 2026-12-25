package dev.ninesliced.configs;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.logging.Logger;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class ChunkSetFileTest {
    private static final Logger LOGGER = Logger.getLogger(ChunkSetFileTest.class.getName());

    @TempDir
    Path dir;

    @Test
    void readsValidFileAndLeavesItInPlace() throws IOException {
        Path file = write(1, 2, 10L, 20L);

        assertEquals(Set.of(10L, 20L), ChunkSetFile.read(file, 1, true, LOGGER));
        assertTrue(Files.exists(file));
        assertEquals(List.of(), corruptFiles());
    }

    @Test
    void truncatedFileIsReplacedByReadableChunksAndKeptAsCopy() throws IOException {
        Path file = write(1, 3, 10L, 20L);
        byte[] original = Files.readAllBytes(file);

        assertEquals(Set.of(10L, 20L), ChunkSetFile.read(file, 1, true, LOGGER));
        assertEquals(Set.of(10L, 20L), ChunkSetFile.read(file, 1, true, LOGGER));
        List<Path> corrupt = corruptFiles();
        assertEquals(1, corrupt.size());
        assertArrayEquals(original, Files.readAllBytes(corrupt.get(0)));
    }

    @Test
    void negativeOrHugeCountDoesNotThrow() throws IOException {
        assertEquals(Set.of(5L), ChunkSetFile.read(write(1, -1675047049, 5L), 1, true, LOGGER));
        assertEquals(Set.of(5L), ChunkSetFile.read(write(1, Integer.MAX_VALUE, 5L), 1, true, LOGGER));
        assertEquals(2, corruptFiles().size());
    }

    @Test
    void unknownVersionIsMovedAsideWithoutReading() throws IOException {
        Path file = write(7, 1, 5L);

        assertEquals(Set.of(), ChunkSetFile.read(file, 1, true, LOGGER));
        assertFalse(Files.exists(file));
        assertEquals(1, corruptFiles().size());
    }

    @Test
    void readOnlyModeLeavesCorruptFileInPlace() throws IOException {
        Path file = write(1, 3, 10L);

        assertEquals(Set.of(10L), ChunkSetFile.read(file, 1, false, LOGGER));
        assertTrue(Files.exists(file));
        assertEquals(List.of(), corruptFiles());
    }

    private Path write(int version, int count, long... chunks) throws IOException {
        ByteBuffer buffer = ByteBuffer.allocate(8 + chunks.length * Long.BYTES);
        buffer.putInt(version).putInt(count);
        for (long chunk : chunks) {
            buffer.putLong(chunk);
        }
        Path file = Files.createTempFile(dir, "player", ".bin");
        Files.write(file, buffer.array());
        return file;
    }

    private List<Path> corruptFiles() throws IOException {
        try (Stream<Path> files = Files.list(dir)) {
            return files.filter(path -> path.toString().endsWith(".corrupt")).toList();
        }
    }
}
