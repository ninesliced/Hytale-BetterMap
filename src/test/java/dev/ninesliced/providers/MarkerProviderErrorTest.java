package dev.ninesliced.providers;

import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.universe.world.worldmap.WorldMapManager.MarkerProvider;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class MarkerProviderErrorTest {
    @Test
    void linkageErrorsStayInsideTheProviderSoTheWorldMapThreadKeepsTicking() {
        var player = new Player() {
            @Override
            public UUID getUuid() {
                throw new NoSuchMethodError("Player.getUuid()");
            }
        };
        List<MarkerProvider> providers = List.of(new PlayerRadarProvider(), new DeathPrivacyProvider(),
            new SpawnPrivacyProvider(), UserMarkerContextMenuProvider.INSTANCE);
        for (MarkerProvider provider : providers) {
            assertDoesNotThrow(() -> provider.update(null, player, null), provider.getClass().getSimpleName());
        }
    }
}
