package cn.epicmc;

import cn.epicmc.foundry.core.event.FoundryBlockListener;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.junit.jupiter.api.Test;

import cn.epicmc.foundry.api.block.BlockFactory;
import cn.epicmc.foundry.api.registry.FoundryRegistries;
import cn.epicmc.foundry.common.block.SimpleBlockInstance;
import cn.epicmc.foundry.core.block.BlockManager;
import cn.epicmc.foundry.core.event.BlockEventDispatcher;
import cn.epicmc.foundry.core.event.BlockChunkListener;
import cn.epicmc.foundry.core.registry.SimpleRegistryManager;
import cn.epicmc.foundry.storage.DatabaseManager;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.UUID;
import java.util.ArrayList;
import io.papermc.paper.threadedregions.scheduler.RegionScheduler;
import java.util.function.Function;
import java.util.logging.Logger;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class BlockEventTest {
    @Test
    void onlyCommitsUncancelledEventsAtMonitor() {
        for (Class<?> type : List.of(BlockBreakEvent.class, BlockExplodeEvent.class,
                EntityExplodeEvent.class)) {
            assertTrue(Arrays.stream(FoundryBlockListener.class.getDeclaredMethods())
                .filter(m -> Arrays.equals(m.getParameterTypes(), new Class<?>[]{type}))
                .map(m -> m.getAnnotation(EventHandler.class))
                .anyMatch(h -> h != null && h.ignoreCancelled() && h.priority() == EventPriority.MONITOR),
                type.getSimpleName());
        }
    }

    private static <T> T stub(Class<T> type, Function<String, Object> response) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
            (proxy, method, args) -> response.apply(method.getName())));
    }

    @Test
    void placementWaitsForFinalDecisionAndRestoresFromChunk(@TempDir Path dir) throws Exception {
        var logger = Logger.getAnonymousLogger();
        var registries = new SimpleRegistryManager(stub(Plugin.class, name -> logger));
        Foundry.createCoreRegistries(registries);
        var definition = new RegistrationTest.Block() {
            @Override public BlockFactory getFactory() {
                return (def, at, context) -> new SimpleBlockInstance(def.getId(), at);
            }
        };
        var item = new RegistrationTest.Item() {
            @Override public Material getBaseMaterial() { return Material.STONE; }
            @Override public NamespacedKey getBlockDefinition() { return definition.getId(); }
        };
        registries.getMutableRegistry(FoundryRegistries.BLOCKS).register(definition.getId(), definition);
        registries.getMutableRegistry(FoundryRegistries.ITEMS).register(item.getId(), item);

        UUID uid = UUID.randomUUID();
        Block[] block = new Block[1];
        World world = stub(World.class, name -> switch (name) {
            case "getUID" -> uid;
            case "getBlockAt" -> block[0];
            case "isChunkLoaded" -> true;
            default -> throw new UnsupportedOperationException(name);
        });
        var location = new Location(world, 2, 3, 4);
        block[0] = stub(Block.class, name -> switch (name) {
            case "getType" -> Material.STONE;
            case "getLocation" -> location;
            default -> throw new UnsupportedOperationException(name);
        });
        var data = stub(PersistentDataContainer.class, name -> "test:item");
        var meta = stub(ItemMeta.class, name -> data);
        var stack = new ItemStack() {
            @Override public boolean hasItemMeta() { return true; }
            @Override public ItemMeta getItemMeta() { return meta; }
            @Override public Material getType() { return Material.STONE; }
        };
        try (var db = new DatabaseManager(dir.resolve("event.db"), logger)) {
            var blocks = new BlockManager(db);
            var events = new FoundryBlockListener(blocks, registries,
                new BlockEventDispatcher(blocks, logger), logger);
            for (boolean cancel : List.of(true, false)) {
                var event = new BlockPlaceEvent(block[0], null, block[0], stack, null, true, EquipmentSlot.HAND);
                events.onBlockPlace(event);
                assertFalse(event.isCancelled());
                assertFalse(blocks.hasBlock(location));
                event.setCancelled(cancel);
                events.finishPlacement(event);
                assertEquals(!cancel, blocks.hasBlock(location));
                assertEquals(cancel, db.chunks().isEmpty());
            }
            var instance = (SimpleBlockInstance) blocks.getBlock(location).orElseThrow();
            instance.setState(cn.epicmc.foundry.api.block.BlockState.ACTIVE);
            blocks.unload(uid, 0, 0);
            var deferred = new ArrayList<Runnable>();
            var scheduler = (RegionScheduler) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{RegionScheduler.class}, (proxy, method, args) -> {
                    assertEquals("execute", method.getName());
                    assertSame(world, args[1]);
                    assertEquals(0, args[2]);
                    assertEquals(0, args[3]);
                    deferred.add((Runnable) args[4]);
                    return null;
                });
            var server = stub(Server.class, name -> switch (name) {
                case "getWorld" -> world;
                case "getRegionScheduler" -> scheduler;
                default -> throw new UnsupportedOperationException(name);
            });
            var chunks = new BlockChunkListener(db, blocks, registries.getRegistry(FoundryRegistries.BLOCKS), logger);
            chunks.restoreLoaded(stub(Plugin.class, name -> server));
            assertFalse(blocks.hasBlock(location));
            assertEquals(1, deferred.size());
            deferred.getFirst().run();
            var restored = blocks.getBlock(location).orElseThrow();
            assertEquals(instance.getUniqueId(), restored.getUniqueId());
            assertEquals(instance.getState(), restored.getState());
            var breaking = new BlockBreakEvent(block[0], null);
            events.onBlockBreak(breaking);
            assertTrue(blocks.hasBlock(location));
            events.finishBreak(breaking);
            assertFalse(blocks.hasBlock(location));
            assertTrue(db.chunks().isEmpty());

            // A definition registered after startup must restore already loaded chunks.
            blocks.registerBlock(restored);
            blocks.unload(uid, 0, 0);
            var definitions = registries.getMutableRegistry(FoundryRegistries.BLOCKS);
            definitions.unregister(definition.getId());
            registries.onBlocksChanged(() -> chunks.retryMissing(stub(Plugin.class, name -> server)));
            chunks.restore(world, 0, 0);
            assertFalse(blocks.hasBlock(location));
            assertFalse(db.chunks().isEmpty());
            definitions.register(definition.getId(), definition);
            definitions.replace(definition.getId(), definition);
            assertEquals(2, deferred.size());
            assertFalse(blocks.hasBlock(location));
            deferred.getLast().run();
            assertEquals(instance.getUniqueId(), blocks.getBlock(location).orElseThrow().getUniqueId());
            events.finishBreak(breaking);

            // A physical break can precede the scheduled startup restore.
            blocks.registerBlock(restored);
            blocks.unload(uid, 0, 0);
            events.finishBreak(breaking);
            deferred.getFirst().run();
            assertTrue(db.chunks().isEmpty());
            assertFalse(blocks.hasBlock(location));
        }
    }
}
