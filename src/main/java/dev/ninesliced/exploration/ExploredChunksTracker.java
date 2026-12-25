package dev.ninesliced.exploration;

import dev.ninesliced.components.ExplorationComponent;
import dev.ninesliced.utils.ChunkUtil;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Set;
import java.util.concurrent.locks.ReadWriteLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.LongConsumer;

/**
 * Thread-safe tracker for the set of explored chunks.
 * Uses a persistent component if available, otherwise falls back to memory storage.
 */
public class ExploredChunksTracker {
    private final LongSet memoryExploredChunks;
    private final ExplorationComponent persistentComponent;
    private final LongSet mapChunks = new LongOpenHashSet();
    private final LongArrayList mapChunkOrder = new LongArrayList();
    private final ReadWriteLock lock = new ReentrantReadWriteLock();

    private volatile int generation = 0;
    private volatile ExploredChunksTracker sharedTracker;

    /**
     * Creates a new tracker.
     *
     * @param component The persistent component to use (can be null).
     */
    public ExploredChunksTracker(@Nullable ExplorationComponent component) {
        this.persistentComponent = component;
        if (component == null) {
            this.memoryExploredChunks = new LongOpenHashSet();
        } else {
            this.memoryExploredChunks = null;
            component.getExploredChunks().forEach((long chunkIndex) -> addMapChunk(chunkIndex));
        }
    }

    private LongSet chunks() {
        return persistentComponent != null ? persistentComponent.getExploredChunks() : memoryExploredChunks;
    }

    private boolean addChunk(long chunkIndex) {
        if (!chunks().add(chunkIndex)) {
            return false;
        }
        addMapChunk(chunkIndex);
        return true;
    }

    private void addMapChunk(long chunkIndex) {
        long mapChunk = ChunkUtil.chunkCoordsToIndex(ChunkUtil.indexToChunkX(chunkIndex) >> 1, ChunkUtil.indexToChunkZ(chunkIndex) >> 1);
        if (mapChunks.add(mapChunk)) {
            mapChunkOrder.add(mapChunk);
        }
    }

    public void setSharedTracker(@Nullable ExploredChunksTracker tracker) {
        this.sharedTracker = tracker;
    }

    @Nullable
    public ExploredChunksTracker getSharedTracker() {
        return sharedTracker;
    }

    /**
     * Marks a single chunk as explored.
     *
     * @param chunkIndex The chunk index to mark.
     * @return true if the chunk was newly added, false if already explored.
     */
    public boolean markChunkExplored(long chunkIndex) {
        boolean added;
        lock.writeLock().lock();
        try {
            added = addChunk(chunkIndex);
        } finally {
            lock.writeLock().unlock();
        }
        ExploredChunksTracker shared = sharedTracker;
        if (added && shared != null) {
            shared.markChunkExplored(chunkIndex);
        }
        return added;
    }

    /**
     * Marks multiple chunks as explored.
     *
     * @param chunkIndices The set of chunk indices.
     * @return the number of newly added chunks.
     */
    public int markChunksExplored(@Nonnull Set<Long> chunkIndices) {
        if (chunkIndices.isEmpty()) return 0;

        int added = 0;
        lock.writeLock().lock();
        try {
            for (Long chunk : chunkIndices) {
                if (addChunk(chunk)) {
                    added++;
                }
            }
        } finally {
            lock.writeLock().unlock();
        }
        ExploredChunksTracker shared = sharedTracker;
        if (added > 0 && shared != null) {
            shared.markChunksExplored(chunkIndices);
        }
        return added;
    }

    public void markChunksExplored(@Nonnull ExploredChunksTracker source) {
        lock.writeLock().lock();
        try {
            source.forEachExploredChunk(this::addChunk);
        } finally {
            lock.writeLock().unlock();
        }
    }

    /**
     * Checks if a chunk has been explored.
     *
     * @param chunkIndex The chunk index.
     * @return True if explored.
     */
    public boolean isChunkExplored(long chunkIndex) {
        lock.readLock().lock();
        try {
            return chunks().contains(chunkIndex);
        } finally {
            lock.readLock().unlock();
        }
    }

    public boolean isMapChunkExplored(long mapChunkIndex) {
        lock.readLock().lock();
        try {
            return mapChunks.contains(mapChunkIndex);
        } finally {
            lock.readLock().unlock();
        }
    }

    /**
     * Gets a snapshot of all explored chunk indices.
     *
     * @return Set of all explored chunk indices.
     */
    @Nonnull
    public LongSet getExploredChunks() {
        lock.readLock().lock();
        try {
            return new LongOpenHashSet(chunks());
        } finally {
            lock.readLock().unlock();
        }
    }

    /**
     * Iterates over all explored chunks without creating a copy.
     * This is the most efficient way to process all explored chunks.
     *
     * @param action The action to perform on each chunk index.
     */
    public void forEachExploredChunk(@Nonnull LongConsumer action) {
        lock.readLock().lock();
        try {
            chunks().forEach(action);
        } finally {
            lock.readLock().unlock();
        }
    }

    public int getMapChunkCount() {
        lock.readLock().lock();
        try {
            return mapChunkOrder.size();
        } finally {
            lock.readLock().unlock();
        }
    }

    public void forEachMapChunk(int from, int to, @Nonnull LongConsumer action) {
        lock.readLock().lock();
        try {
            int end = Math.min(to, mapChunkOrder.size());
            for (int i = from; i < end; i++) {
                action.accept(mapChunkOrder.getLong(i));
            }
        } finally {
            lock.readLock().unlock();
        }
    }

    public int getGeneration() {
        return generation;
    }

    /**
     * Gets the count of explored chunks.
     *
     * @return The number of explored chunks.
     */
    public int getExploredCount() {
        lock.readLock().lock();
        try {
            return chunks().size();
        } finally {
            lock.readLock().unlock();
        }
    }

    /**
     * Clears all explored chunks data.
     */
    public void clear() {
        lock.writeLock().lock();
        try {
            chunks().clear();
            mapChunks.clear();
            mapChunkOrder.clear();
            generation++;
        } finally {
            lock.writeLock().unlock();
        }
    }
}
