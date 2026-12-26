package cn.epicmc.foundry.network;

import cn.epicmc.foundry.api.network.NetworkType;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.junit.jupiter.api.Test;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import static org.junit.jupiter.api.Assertions.*;

class NetworkCleanupTest {
    @Test void invalidNodeCanBeRemovedWithoutWaitingForAnotherWriter() throws Exception {
        var manager = new SimpleNetworkManager(Logger.getAnonymousLogger());
        var type = new NetworkType() {
            public NamespacedKey getId() { return new NamespacedKey("demo", "pipes"); }
            public String getDisplayName() { return "Pipes"; }
        };
        var id = UUID.randomUUID();
        var node = new SimpleNetworkNode(id, type, new Location(null, 0, 0, 0)) {
            @Override public boolean isValid() { return false; }
        };
        manager.registerNode(node).get(5, TimeUnit.SECONDS);
        manager.cleanup().get(5, TimeUnit.SECONDS);
        assertTrue(manager.getNode(id).isEmpty());
        assertTrue(manager.getAllNetworks().isEmpty());
    }
}
