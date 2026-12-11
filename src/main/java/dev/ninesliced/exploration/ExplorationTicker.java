package dev.ninesliced.exploration;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.Universe;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.WorldMapTracker;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import dev.ninesliced.configs.ModConfig;
import dev.ninesliced.managers.PlayerRadarManager;
import dev.ninesliced.managers.MapPrivacyManager;
import dev.ninesliced.managers.WorldBorderManager;
import dev.ninesliced.utils.WorldMapHook;
import dev.ninesliced.utils.PlayerRefUtil;

import javax.annotation.Nonnull;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import dev.ninesliced.utils.PlayerRefUtil;

/**
 * Ticker service that updates exploration status for players periodically.
 */
public class ExplorationTicker {
    private static final Logger LOGGER = Logger.getLogger(ExplorationTicker.class.getName());
    private static ExplorationTicker INSTANCE;
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "BetterMap-ExplorationTicker");
        t.setDaemon(true);
        return t;
    });
    private boolean isRunning = false;
    
    /** Maximum time budget per world tick in nanoseconds (15ms) */
    private static final long MAX_TICK_BUDGET_NS = 15_000_000L;

    private ExplorationTicker() {
    }

    /**
     * Gets the singleton instance of the ticker.
     *
     * @return The ticker instance.
     */
    @Nonnull
    public static ExplorationTicker getInstance() {
        if (INSTANCE == null) {
            INSTANCE = new ExplorationTicker();
        }
        return INSTANCE;
    }

    /**
     * Starts the scheduled ticker task.
     */
    public void start() {
        if (isRunning) {
            return;
        }
        isRunning = true;
        int updateRateMs = ModConfig.getInstance().getUpdateRateMs();
        scheduler.scheduleAtFixedRate(this::tick, 1000, updateRateMs, TimeUnit.MILLISECONDS);
        LOGGER.info("Exploration Ticker started with update rate: " + updateRateMs + "ms");
    }

    /**
     * Schedules a one-off task to run on the ticker thread.
     *
     * @param task The task to run.
     */
    public void scheduleUpdate(Runnable task) {
        if (!isRunning) {
            return;
        }
        scheduler.schedule(task, 50, TimeUnit.MILLISECONDS);
    }

    /**
     * Schedules a task to run after a specified delay.
     *
     * @param task  The task to run.
     * @param delay The delay.
     * @param unit  The time unit.
     */
    public void scheduleDelayedTask(Runnable task, long delay, TimeUnit unit) {
        if (!isRunning) {
            return;
        }
        scheduler.schedule(task, delay, unit);
    }

    /**
     * Stops the ticker and shuts down the scheduler.
     */
    public void stop() {
        if (!isRunning) {
            return;
        }
        isRunning = false;
        scheduler.shutdown();
        try {
            if (!scheduler.awaitTermination(5, TimeUnit.SECONDS)) {
                LOGGER.warning("Exploration ticker did not terminate in time, forcing shutdown...");
                scheduler.shutdownNow();
            }
        } catch (InterruptedException e) {
            scheduler.shutdownNow();
            Thread.currentThread().interrupt();
        }
        LOGGER.info("Exploration Ticker stopped.");
    }

    private void tick() {
        if (!isRunning) return;

        Universe universe = Universe.get();
        if (universe == null) return;

        universe.getWorlds().values().forEach(world -> {
            if (world == null || !world.isAlive()) return;

            try {
                world.execute(() -> {
                    if (!world.isAlive()) return;
                    long startNs = System.nanoTime();
                    updateWorldPlayers(world, startNs);
                    PlayerRadarManager.getInstance().updateRadarData(world);
                    // Player markers work in every world, even when exploration is not tracked.
                    MapPrivacyManager.getInstance().refreshWorldProviders(world);
                    WorldBorderManager.getInstance().hookWorldMapManager(world);
                });
            } catch (IllegalThreadStateException ignored) {
            } catch (Exception ignored) {
            }
        });
    }

    /**
     * Updates all players in a world with time budgeting.
     * If we exceed the time budget, remaining players are skipped until next tick.
     */
    private void updateWorldPlayers(World world, long startNs) {
        if (world == null || !world.isAlive()) return;

        try {
            for (PlayerRef ref : world.getPlayerRefs()) {
                if (ref == null) continue;
                
                long elapsed = System.nanoTime() - startNs;
                if (elapsed > MAX_TICK_BUDGET_NS) {
                    LOGGER.fine("[TICK BUDGET] Exceeded " + (elapsed / 1_000_000) + "ms budget for world " + 
                               world.getName() + ", deferring remaining players");
                    break;
                }

                Ref<EntityStore> playerRef = ref.getReference();
                if (playerRef == null || !playerRef.isValid()) continue;

                try {
                    Player player = playerRef.getStore().getComponent(playerRef, Player.getComponentType());
                    if (player == null) continue;

                    ExplorationTracker.PlayerExplorationData data = ExplorationTracker.getInstance().getPlayerData(PlayerRefUtil.getUsername(player));
                    if (data == null) continue;

                    World playerWorld = player.getWorld();
                    if (playerWorld == null || !playerWorld.getName().equals(world.getName())) continue;

                    WorldMapTracker tracker = PlayerRefUtil.resolve(player).getWorldMapTracker();
                    if (tracker == null) continue;

                    TransformComponent tc = playerRef.getStore().getComponent(playerRef, TransformComponent.getComponentType());
                    if (tc != null) {
                        var pos = tc.getPosition();
                        WorldMapHook.updateExplorationState(player, tracker, pos.x, pos.z);
                    }
                } catch (IllegalThreadStateException its) {
                    return;
                } catch (Exception e) {
                    LOGGER.fine("Error updating player in world " + world.getName() + ": " + e.getMessage());
                }
            }
        } catch (Exception ignored) {
        }
    }
}
