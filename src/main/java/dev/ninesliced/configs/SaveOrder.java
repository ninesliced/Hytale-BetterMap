package dev.ninesliced.configs;

import javax.annotation.Nonnull;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Predicate;

/**
 * Orders concurrent saves of the same file, so that an older snapshot never replaces a newer save
 * or brings back a file that was reset in the meantime. Files are only tracked while a save is pending.
 */
final class SaveOrder {

    private final AtomicLong sequence = new AtomicLong();
    private final Map<Path, PendingFile> pendingFiles = new ConcurrentHashMap<>();

    /**
     * Starts a save. Must be called before the data to save is copied.
     */
    @Nonnull
    Ticket begin(@Nonnull Path file) {
        PendingFile pending = pendingFiles.compute(file, (path, current) -> {
            PendingFile entry = current == null ? new PendingFile() : current;
            entry.tickets++;
            return entry;
        });
        return new Ticket(file, pending, sequence.incrementAndGet());
    }

    /**
     * Makes every save started so far for the matching files obsolete.
     * Must be called after the live data was cleared and before the files are deleted.
     */
    void discardPending(@Nonnull Predicate<Path> files) {
        long newest = sequence.get();
        pendingFiles.forEach((file, pending) -> {
            if (files.test(file)) {
                synchronized (pending) {
                    pending.newest = Math.max(pending.newest, newest);
                }
            }
        });
    }

    int trackedFiles() {
        return pendingFiles.size();
    }

    private static final class PendingFile {
        private int tickets;
        private long newest;
    }

    final class Ticket implements AutoCloseable {
        private final Path file;
        private final PendingFile pending;
        private final long number;

        private Ticket(Path file, PendingFile pending, long number) {
            this.file = file;
            this.pending = pending;
            this.number = number;
        }

        /**
         * The temporary file of this save, never shared with another pending save.
         */
        @Nonnull
        Path tempFile() {
            return file.resolveSibling(file.getFileName() + "." + number + ".tmp");
        }

        /**
         * Moves the completely written temporary file into place, unless this save is obsolete.
         */
        void publish() throws IOException {
            synchronized (pending) {
                if (number <= pending.newest) {
                    return;
                }
                try {
                    Files.move(tempFile(), file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (AtomicMoveNotSupportedException e) {
                    Files.move(tempFile(), file, StandardCopyOption.REPLACE_EXISTING);
                }
                pending.newest = number;
            }
        }

        @Override
        public void close() {
            pendingFiles.computeIfPresent(file, (path, entry) -> --entry.tickets == 0 ? null : entry);
        }
    }
}
