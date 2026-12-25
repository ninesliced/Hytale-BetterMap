package dev.ninesliced.configs;

import javax.annotation.Nonnull;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.HashSet;
import java.util.Set;
import java.util.logging.Logger;

final class ChunkSetFile {

    private static final int HEADER_BYTES = 8;

    private ChunkSetFile() {
    }

    /**
     * Reads a chunk set. A damaged file is kept as a .corrupt copy and replaced by its readable chunks.
     *
     * @throws IOException If the file could not be read, or is damaged and could not be set aside.
     *                     The original file is still in place then and must not be overwritten.
     */
    @Nonnull
    static Set<Long> read(@Nonnull Path file, int expectedVersion, boolean moveCorruptAside, @Nonnull Logger logger) throws IOException {
        byte[] original = Files.readAllBytes(file);
        ByteBuffer buffer = ByteBuffer.wrap(original);
        if (buffer.remaining() < HEADER_BYTES) {
            reportCorrupt(file, "file is too short", moveCorruptAside, logger);
            return new HashSet<>();
        }

        int version = buffer.getInt();
        if (version != expectedVersion) {
            if (moveCorruptAside) {
                reportCorrupt(file, "unsupported version " + version, true, logger);
            }
            return new HashSet<>();
        }

        int count = buffer.getInt();
        boolean exactLength = buffer.remaining() % Long.BYTES == 0;
        int available = buffer.remaining() / Long.BYTES;
        int readable = count < 0 ? available : Math.min(count, available);
        Set<Long> chunks = new HashSet<>(readable);
        for (int i = 0; i < readable; i++) {
            chunks.add(buffer.getLong());
        }

        if (count != available || !exactLength) {
            String reason = "header count " + count + " does not match " + available + " stored chunks";
            if (moveCorruptAside && !chunks.isEmpty()) {
                replaceCorrupt(file, reason, original, expectedVersion, chunks, logger);
            } else {
                reportCorrupt(file, reason, moveCorruptAside, logger);
            }
        }
        return chunks;
    }

    private static void reportCorrupt(@Nonnull Path file, @Nonnull String reason, boolean moveAside, @Nonnull Logger logger) throws IOException {
        if (!moveAside) {
            logger.warning("Corrupt exploration file " + file + ": " + reason);
            return;
        }

        Path target = corruptPath(file);
        try {
            Files.move(file, target);
        } catch (IOException e) {
            throw new IOException("corrupt file (" + reason + ") could not be moved aside: " + e, e);
        }
        logger.severe("Corrupt exploration file " + file + " (" + reason + "), moved to " + target.getFileName());
    }

    private static void replaceCorrupt(Path file, String reason, byte[] original, int version, Set<Long> chunks, Logger logger) throws IOException {
        ByteBuffer recovered = ByteBuffer.allocate(HEADER_BYTES + chunks.size() * Long.BYTES);
        recovered.putInt(version).putInt(chunks.size());
        for (long chunk : chunks) {
            recovered.putLong(chunk);
        }

        Path target = corruptPath(file);
        Path tempFile = file.resolveSibling(file.getFileName() + ".recovered.tmp");
        try {
            // The damaged file stays in place until both the recovered chunks and its copy are on disk.
            Files.write(tempFile, recovered.array(), StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE, StandardOpenOption.SYNC);
            try {
                Files.write(target, original, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE, StandardOpenOption.SYNC);
                try {
                    Files.move(tempFile, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (AtomicMoveNotSupportedException e) {
                    Files.move(tempFile, file, StandardCopyOption.REPLACE_EXISTING);
                }
            } catch (IOException e) {
                Files.deleteIfExists(target);
                throw e;
            }
        } catch (IOException e) {
            Files.deleteIfExists(tempFile);
            throw new IOException("corrupt file (" + reason + ") could not be replaced: " + e, e);
        }
        logger.severe("Corrupt exploration file " + file + " (" + reason + "), kept as " + target.getFileName() + " and recovered " + chunks.size() + " chunks");
    }

    private static Path corruptPath(Path file) {
        return file.resolveSibling(file.getFileName() + "." + System.currentTimeMillis() + ".corrupt");
    }
}
