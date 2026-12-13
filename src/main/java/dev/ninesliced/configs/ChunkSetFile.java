package dev.ninesliced.configs;

import javax.annotation.Nonnull;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import java.util.logging.Logger;

final class ChunkSetFile {

    private static final int HEADER_BYTES = 8;

    private ChunkSetFile() {
    }

    @Nonnull
    static Set<Long> read(@Nonnull Path file, int expectedVersion, boolean moveCorruptAside, @Nonnull Logger logger) throws IOException {
        ByteBuffer buffer = ByteBuffer.wrap(Files.readAllBytes(file));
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
            reportCorrupt(file, "header count " + count + " does not match " + available + " stored chunks", moveCorruptAside, logger);
        }
        return chunks;
    }

    private static void reportCorrupt(@Nonnull Path file, @Nonnull String reason, boolean moveAside, @Nonnull Logger logger) {
        if (!moveAside) {
            logger.warning("Corrupt exploration file " + file + ": " + reason);
            return;
        }

        Path target = file.resolveSibling(file.getFileName() + "." + System.currentTimeMillis() + ".corrupt");
        try {
            Files.move(file, target);
            logger.severe("Corrupt exploration file " + file + " (" + reason + "), moved to " + target.getFileName());
        } catch (IOException e) {
            logger.severe("Corrupt exploration file " + file + " (" + reason + "), could not move it aside: " + e.getMessage());
        }
    }
}
