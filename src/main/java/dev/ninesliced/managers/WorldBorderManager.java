package dev.ninesliced.managers;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.math.util.ChunkUtil;
import com.hypixel.hytale.protocol.packets.worldmap.MapChunk;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import com.hypixel.hytale.protocol.packets.worldmap.MapImage;
import com.hypixel.hytale.protocol.packets.worldmap.UpdateWorldMap;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.core.universe.world.worldmap.WorldMapManager;
import dev.ninesliced.configs.ModConfig;
import dev.ninesliced.utils.MapImageCompat;
import dev.ninesliced.utils.ReflectionHelper;
import dev.ninesliced.utils.WorldBorderRenderer;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.lang.ref.WeakReference;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

/**
 * Manages world border rendering by modifying map chunk images in the WorldMapManager's cache.
 */
public class WorldBorderManager {

    private static final Logger LOGGER = Logger.getLogger(WorldBorderManager.class.getName());
    private static WorldBorderManager instance;

    private final Set<String> registeredWorlds = new HashSet<>();
    private final Map<String, Map<Long, WeakReference<MapImage>>> processedChunks = new ConcurrentHashMap<>();
    private final Map<String, List<MapChunk>> chunksToResend = new ConcurrentHashMap<>();

    private WorldBorderManager() {
    }

    /**
     * Gets the singleton instance of the WorldBorderManager.
     *
     * @return The manager instance.
     */
    public static synchronized WorldBorderManager getInstance() {
        if (instance == null) {
            instance = new WorldBorderManager();
        }
        return instance;
    }

    /**
     * Registers border rendering for a player's world.
     *
     * @param player The player to register.
     */
    public void registerForPlayer(@Nonnull Player player) {
        World world = player.getWorld();
        if (world != null) {
            registerForWorld(world);
        }
    }

    /**
     * Registers border rendering for a specific world.
     *
     * @param world The world to register for.
     */
    public void registerForWorld(@Nonnull World world) {
        String worldName = world.getName();
        if (!registeredWorlds.contains(worldName)) {
            registeredWorlds.add(worldName);
            processedChunks.put(worldName, new ConcurrentHashMap<>());
        }
    }

    /**
     * Clears all caches. Call when border settings change globally.
     */
    public void clearAllCaches() {
        processedChunks.values().forEach(Map::clear);
    }

    /**
     * Cleans up all registered worlds.
     */
    public void cleanup() {
        registeredWorlds.clear();
        processedChunks.clear();
        chunksToResend.clear();
    }

    /**
     * Hooks into a world's WorldMapManager to modify chunk images with the world border.
     *
     * @param world The world to process.
     */
    public void hookWorldMapManager(@Nonnull World world) {
        ModConfig config = ModConfig.getInstance();
        if (!config.isWorldBorderEnabled()) {
            return;
        }

        String worldName = world.getName();
        Map<Long, WeakReference<MapImage>> processed = processedChunks.computeIfAbsent(worldName, k -> new ConcurrentHashMap<>());
        List<MapChunk> toResend = chunksToResend.computeIfAbsent(worldName, k -> new ArrayList<>());

        try {
            WorldMapManager mapManager = world.getWorldMapManager();
            if (mapManager == null) {
                return;
            }

            Object imageCache = ReflectionHelper.getFieldValueRecursive(mapManager, "imageCache");
            if (imageCache == null) return;
            // snapshot() takes the native cache lock and excludes in-progress renders.
            Object imagesField = ReflectionHelper.invokeMethod(imageCache, "snapshot", new Class<?>[0], new Object[0]);
            if (!(imagesField instanceof Long2ObjectMap<?>)) return;
            toResend.clear();
            processImageCache(imagesField, processed, toResend);

            if (!toResend.isEmpty()) {
                sendModifiedChunksToPlayers(world, toResend);
                toResend.clear();
            }
        } catch (Exception e) {
            LOGGER.fine("Failed to process world border: " + e.getMessage());
        }
    }

    private void sendModifiedChunksToPlayers(@Nonnull World world, @Nonnull List<MapChunk> chunks) {
        if (chunks.isEmpty()) {
            return;
        }

        try {
            MapChunk[] chunkArray = chunks.toArray(new MapChunk[0]);
            UpdateWorldMap packet = new UpdateWorldMap(chunkArray, null, null);

            for (PlayerRef player : world.getPlayerRefs()) {
                try {
                    Ref<EntityStore> ref = player.getReference();
                    if (ref == null || !ref.isValid()) {
                        continue;
                    }

                    PlayerRef playerRef = ref.getStore().getComponent(ref, PlayerRef.getComponentType());
                    if (playerRef != null) {
                        playerRef.getPacketHandler().write(packet);
                    }
                } catch (Exception ignored) {}
            }
        } catch (Exception e) {
            LOGGER.warning("Failed to send border chunks: " + e.getMessage());
        }
    }

    void processImageCache(Object imagesMap, Map<Long, WeakReference<MapImage>> processed, List<MapChunk> toResend) {
        if (!(imagesMap instanceof Long2ObjectMap<?> images)) return;
        for (var entry : images.long2ObjectEntrySet()) {
            if (entry.getValue() != null) {
                processImageEntry(entry.getLongKey(), entry.getValue(), processed, toResend);
            }
        }
    }
    private void processImageEntry(long chunkIndex, Object imageEntry, Map<Long, WeakReference<MapImage>> processed, List<MapChunk> toResend) {
        int chunkX = ChunkUtil.xOfChunkIndex(chunkIndex);
        int chunkZ = ChunkUtil.zOfChunkIndex(chunkIndex);
        try {
            Object mapImageObj = ReflectionHelper.getFieldValueRecursive(imageEntry, "image");
            if (mapImageObj instanceof MapImage mapImage) {
                var previous = processed.get(chunkIndex);
                if (previous != null && previous.get() == mapImage) return;
                if (!WorldBorderRenderer.chunkIntersectsBorder(chunkX, chunkZ)) {
                    processed.put(chunkIndex, new WeakReference<>(mapImage));
                    return;
                }
                int[] pixels = MapImageCompat.unpackPixels(mapImage);
                if (pixels != null && mapImage.width > 0 && mapImage.height > 0) {
                    WorldBorderRenderer.renderBorderOnData(pixels, mapImage.width, mapImage.height, chunkX, chunkZ);
                    MapImageCompat.repackPixels(mapImage, pixels);
                    processed.put(chunkIndex, new WeakReference<>(mapImage));
                    toResend.add(new MapChunk(chunkX, chunkZ, mapImage));
                }
            }
        } catch (Exception ignored) {}
    }
}
