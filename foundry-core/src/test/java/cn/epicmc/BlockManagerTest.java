package cn.epicmc;

import cn.epicmc.foundry.api.block.BlockState;
import cn.epicmc.foundry.api.FoundryAPI;
import cn.epicmc.foundry.api.block.BlockIdentity;
import cn.epicmc.foundry.common.block.SimpleBlockInstance;
import cn.epicmc.foundry.core.block.BlockManager;
import cn.epicmc.foundry.storage.DatabaseManager;
import org.bukkit.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

class BlockManagerTest {
    @Test
    void loadedIdentitiesAreIsolatedSnapshots() {
        UUID uid = UUID.randomUUID();
        World world = (World) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{World.class},
            (proxy, method, args) -> {
                if (method.getName().equals("getUID")) return uid;
                throw new UnsupportedOperationException(method.getName());
            });
        var at = new Location(world, -0.5, 10, 16);
        var manager = new BlockManager();
        var key = new NamespacedKey("test", "ore");
        var first = new SimpleBlockInstance(key, at);
        FoundryAPI.bindBlockLookup(manager::getBlock);
        FoundryAPI.bindChunkBlockLookup(manager::getLoadedBlocks);
        try {
            assertTrue(FoundryAPI.getBlockIdentity(at).isEmpty());
            manager.registerBlock(first);
            var expected = new BlockIdentity(uid, -1, 10, 16, first.getUniqueId(), key);
            assertEquals(expected, FoundryAPI.getBlockIdentity(at).orElseThrow());
            var saved = FoundryAPI.getLoadedBlocks(uid, -1, 1);
            assertEquals(java.util.List.of(expected), saved);
            assertThrows(UnsupportedOperationException.class, saved::clear);
            assertTrue(FoundryAPI.getLoadedBlocks(uid, 0, 1).isEmpty());
            assertTrue(FoundryAPI.getLoadedBlocks(UUID.randomUUID(), -1, 1).isEmpty());
            manager.registerBlock(new SimpleBlockInstance(key, at));
            assertNotEquals(expected, FoundryAPI.getBlockIdentity(at).orElseThrow());
            assertEquals(expected, saved.getFirst());
            manager.unload(uid, -1, 1);
            assertTrue(FoundryAPI.getLoadedBlocks(uid, -1, 1).isEmpty());
            manager.registerBlock(first);
        } finally {
            FoundryAPI.shutdown();
        }
        assertTrue(FoundryAPI.getBlockIdentity(at).isEmpty());
        assertTrue(FoundryAPI.getLoadedBlocks(uid, -1, 1).isEmpty());
    }

    @Test
    void unloadPreservesStateAndStaleRemovalCannotDeleteReplacement(@TempDir Path dir) throws Exception {
        UUID uid = UUID.randomUUID();
        World world = (World) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{World.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "getUID" -> uid;
                case "isChunkLoaded" -> true;
                default -> throw new UnsupportedOperationException(method.getName());
            });
        Location at = new Location(world, -1, 63, 0);
        var key = new NamespacedKey("test", "machine");
        try (var db = new DatabaseManager(dir.resolve("test.db"), Logger.getAnonymousLogger())) {
            var manager = new BlockManager(db);
            var old = new SimpleBlockInstance(key, at);
            var current = new SimpleBlockInstance(key, at);
            manager.registerBlock(old);
            manager.registerBlock(current);
            manager.unregisterBlock(old);
            assertSame(current, manager.getBlock(at).orElseThrow());
            assertTrue(manager.getBlock(old.getUniqueId()).isEmpty());
            current.setState(BlockState.ACTIVE);
            manager.unload(uid, -1, 0);
            assertEquals(0, manager.getBlockCount());
            var row = db.rows(uid, -1, 0).getFirst();
            assertEquals("ACTIVE", row.state());
            assertEquals(current.getUniqueId(), row.id());
            manager.registerBlock(current);
            manager.unregisterBlock(current);
            assertTrue(db.chunks().isEmpty());
        }
    }
}
