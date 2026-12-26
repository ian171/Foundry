package cn.epicmc;

import cn.epicmc.foundry.api.fluid.FluidStack;
import cn.epicmc.foundry.api.recipe.Recipe;
import cn.epicmc.foundry.api.registry.*;
import cn.epicmc.foundry.core.registry.SimpleRegistryManager;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import java.lang.reflect.Proxy;
import java.util.*;
import java.util.concurrent.*;
import java.util.logging.Logger;

import static cn.epicmc.foundry.api.registry.FoundryRegistries.*;
import static cn.epicmc.foundry.api.registry.RegistrationPhase.*;
import static org.junit.jupiter.api.Assertions.*;

class ReloadTest {
    private final SimpleRegistryManager manager = new SimpleRegistryManager((Plugin)
        Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Plugin.class},
            (proxy, method, args) -> Logger.getAnonymousLogger()));
    private final RegistryKey<String> names = RegistryKey.of("test", "names", String.class);
    private final NamespacedKey key = new NamespacedKey("test", "one");
    private final NamespacedKey foreign = new NamespacedKey("other", "one");

    ReloadTest() {
        Foundry.createCoreRegistries(manager);
        manager.createRegistry(names, true);
    }

    @Test void immutableViewsAndReverseLookupFollowSuccessfulWritesOnly() {
        var registry = manager.getMutableRegistry(names);
        registry.register(key, "old");
        var old = registry.values();
        var keys = registry.keys();
        registry.register(foreign, "other");
        assertThrows(RegistrationException.class, () -> registry.register(key, "new"));
        assertThrows(RegistrationException.class, () -> registry.replace(key, "other"));
        assertEquals(2, registry.revision());
        registry.replace(key, "new");
        assertTrue(registry.getKey("old").isEmpty());
        assertEquals(key, registry.getKey("new").orElseThrow());
        assertEquals(List.of("old"), List.copyOf(old));
        assertEquals(Set.of(key), keys);
        assertThrows(UnsupportedOperationException.class, old::clear);
        registry.unregister(key);
        assertEquals(4, registry.revision());
        assertTrue(registry.getKey("new").isEmpty());
        assertThrows(RegistrationException.class, () -> registry.replace(key, "missing"));
        assertThrows(RegistrationException.class, () -> registry.unregister(key));
    }

    @Test void reloadPublishesAllSlicesPreservingOtherAddonsAndExistingHandles() {
        var registry = manager.getMutableRegistry(names);
        registry.register(foreign, "other");
        registry.register(key, "old");
        var blocks = manager.getRegistry(BLOCKS);
        var block = new RegistrationTest.Block();
        var changed = new NamespacedKey("test", "two");
        manager.reload("test", update -> {
            update.set(names, Map.of(changed, "new"));
            update.set(BLOCKS, Map.of(block.getId(), block));
            assertTrue(blocks.isEmpty());
            assertFalse(registry.contains(changed));
        });
        assertSame(block, blocks.get(block.getId()).orElseThrow());
        assertEquals(Set.of(foreign, changed), registry.keys());
        manager.reload("test", update -> update.set(names, Map.of()));
        assertEquals(Set.of(foreign), registry.keys());
        assertTrue(blocks.contains(block.getId()));
    }

    @Test void invalidReferencesAndEditorFailuresRollbackEveryRegistry() {
        var registry = manager.getMutableRegistry(names);
        registry.register(key, "old");
        var recipe = new Recipe(key, key, Map.of(Material.COAL, 1), FluidStack.EMPTY,
            Map.of(Material.IRON_INGOT, 1), FluidStack.EMPTY, 1, 2);
        assertThrows(IllegalArgumentException.class, () -> manager.reload("test", update -> {
            update.set(names, Map.of(key, "new"));
            update.set(RECIPES, Map.of(key, recipe));
        }));
        assertThrows(IllegalStateException.class, () -> manager.reload("test", update -> {
            update.set(names, Map.of(key, "new"));
            throw new IllegalStateException("Invalid configuration");
        }));
        assertThrows(IllegalArgumentException.class, () -> manager.reload("test", update ->
            update.set(names, Map.of(foreign, "hijack"))));
        assertThrows(IllegalArgumentException.class, () -> manager.reload("test", update -> {
            update.set(names, Map.of());
            update.set(names, Map.of());
        }));
        assertEquals("old", registry.get(key).orElseThrow());
        assertEquals(1, registry.revision());
        assertEquals(0, manager.getRegistry(RECIPES).revision());
    }

    @Test void invalidDefinitionAndCarrierMigrationLeaveExistingBlockUntouched() {
        var block = new RegistrationTest.Block();
        var blocks = manager.getMutableRegistry(BLOCKS);
        blocks.register(block.getId(), block);
        var changed = new RegistrationTest.Block() {
            @Override public Material getBaseMaterial() { return Material.DIRT; }
        };
        assertThrows(IllegalArgumentException.class, () -> blocks.replace(block.getId(), changed));
        assertThrows(IllegalArgumentException.class, () -> manager.reload("test", update ->
            update.set(BLOCKS, Map.of(key, block))));
        assertSame(block, blocks.get(block.getId()).orElseThrow());
    }

    @Test void removingReferencedBlockRequiresCoordinatedItemUpdate() {
        var block = new RegistrationTest.Block();
        var item = new RegistrationTest.Item() {
            @Override public NamespacedKey getBlockDefinition() { return block.getId(); }
        };
        manager.reload("test", update -> {
            update.set(ITEMS, Map.of(item.getId(), item));
            update.set(BLOCKS, Map.of(block.getId(), block));
        });
        assertThrows(IllegalArgumentException.class, () -> manager.reload("test",
            update -> update.set(BLOCKS, Map.of())));
        assertTrue(manager.getRegistry(BLOCKS).contains(block.getId()));
        manager.reload("test", update -> {
            update.set(BLOCKS, Map.of());
            update.set(ITEMS, Map.of());
        });
        assertTrue(manager.getRegistry(BLOCKS).isEmpty());
        assertTrue(manager.getRegistry(ITEMS).isEmpty());
    }

    @Test void frozenAndShutdownHandlesRejectWrites() {
        var staticRegistry = manager.getMutableRegistry(ENERGY_UNITS);
        var dynamic = manager.getMutableRegistry(names);
        manager.transitionTo(REGISTRY);
        manager.transitionTo(WORLD_LOAD);
        manager.transitionTo(RUNTIME);
        assertFalse(staticRegistry.isOpen());
        assertThrows(IllegalStateException.class, () -> manager.reload("test", update ->
            update.set(ENERGY_UNITS, Map.of())));
        dynamic.register(key, "live");
        manager.transitionTo(SHUTDOWN);
        assertFalse(dynamic.isOpen());
        assertThrows(IllegalStateException.class, () -> dynamic.unregister(key));
        assertThrows(IllegalStateException.class, () -> manager.reload("test", update -> {}));
    }

    @Test void concurrentWriterCannotBeLostDuringConfigurationBuild() throws Exception {
        var registry = manager.getMutableRegistry(names);
        var staged = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var result = executor.submit(() -> manager.reload("test", update -> {
                update.set(names, Map.of(key, "stale"));
                staged.countDown();
                try {
                    assertTrue(release.await(5, TimeUnit.SECONDS));
                } catch (InterruptedException ex) {
                    throw new AssertionError(ex);
                }
            }));
            assertTrue(staged.await(5, TimeUnit.SECONDS));
            registry.register(foreign, "other");
            release.countDown();
            var error = assertThrows(ExecutionException.class, () -> result.get(5, TimeUnit.SECONDS));
            assertInstanceOf(ConcurrentModificationException.class, error.getCause());
            assertEquals(Set.of(foreign), registry.keys());
        }
    }
}
