package cn.epicmc;

import cn.epicmc.foundry.api.block.*;
import cn.epicmc.foundry.api.capability.*;
import cn.epicmc.foundry.api.fluid.FluidStack;
import cn.epicmc.foundry.api.machine.*;
import cn.epicmc.foundry.api.network.*;
import cn.epicmc.foundry.api.recipe.Recipe;
import cn.epicmc.foundry.common.block.SimpleBlockInstance;
import cn.epicmc.foundry.core.block.BlockManager;
import cn.epicmc.foundry.core.registry.SimpleRegistryManager;
import cn.epicmc.foundry.machine.ProcessingMachine;
import cn.epicmc.foundry.storage.DatabaseManager;
import io.papermc.paper.threadedregions.scheduler.RegionScheduler;
import org.bukkit.*;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.*;
import java.util.logging.Logger;

import static cn.epicmc.foundry.api.capability.Direction.*;
import static cn.epicmc.foundry.api.registry.FoundryRegistries.BLOCKS;
import static org.junit.jupiter.api.Assertions.*;

class PipeLifecycleTest {
    private static class Pump extends RegistrationTest.Block implements PipeDefinition {
        public Pipe pipe(BlockInstance instance) { return Pipe.pump(EAST, 40); }
    }

    private static class Press extends RegistrationTest.Block implements MachineDefinition {
        public NamespacedKey getId() { return new NamespacedKey("test", "press"); }
        public MachineSpec machineSpec() { return new MachineSpec(0, 100, 5, 1); }
        public Ports ports() { return new Ports(Map.of(EAST, PortMode.OUTPUT, WEST, PortMode.INPUT), Map.of()); }
    }

    private interface Response { Object handle(String method, Object[] args); }

    private static <T> T stub(Class<T> type, Response response) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
            (p, m, args) -> response.handle(m.getName(), args)));
    }

    @Test void loadedBlocksFollowRegionSchedulerAndDetachOnUnload(@TempDir Path dir) throws Exception {
        var id = UUID.randomUUID();
        var world = stub(World.class, (m, a) -> m.equals("getUID") ? id : true);
        var chunks = new ArrayList<Integer>();
        var callbacks = new ArrayDeque<Runnable>();
        var scheduler = stub(RegionScheduler.class, (m, a) -> {
            assertEquals("execute", m);
            assertSame(world, a[1]);
            chunks.add((int) a[2]);
            callbacks.add((Runnable) a[4]);
            return null;
        });
        var server = stub(Server.class, (m, a) -> m.equals("getWorld") ? world : scheduler);
        var log = Logger.getAnonymousLogger();
        var plugin = stub(Plugin.class, (m, a) -> m.equals("getLogger") ? log : server);
        var registry = new SimpleRegistryManager(plugin);
        Foundry.createCoreRegistries(registry);
        var pump = new Pump();
        var press = new Press();
        registry.getMutableRegistry(BLOCKS).register(pump.getId(), pump);
        registry.getMutableRegistry(BLOCKS).register(press.getId(), press);
        try (var db = new DatabaseManager(dir.resolve("blocks.db"), log)) {
            var blocks = new BlockManager(db);
            var network = blocks.enableTransfers(plugin, registry.getRegistry(BLOCKS));
            var from = new ProcessingMachine(UUID.randomUUID(), press.getId(),
                new Location(world, -2, 60, 0), press.machineSpec());
            var to = new ProcessingMachine(UUID.randomUUID(), press.getId(),
                new Location(world, 0, 60, 0), press.machineSpec());
            var driver = new SimpleBlockInstance(pump.getId(), new Location(world, -1, 60, 0));
            var fluid = FluidStack.of(Material.WATER, 80);
            from.insert(Material.ICE, 1, false);
            from.tick(List.of(new Recipe(new NamespacedKey("test", "melt"), press.getId(),
                Map.of(Material.ICE, 1), FluidStack.EMPTY, Map.of(), fluid, 0, 1)));
            blocks.registerBlock(from);
            blocks.registerBlock(driver);
            blocks.registerBlock(to);
            assertTrue(from.getCapability(FoundryCapabilities.FLUID, NORTH).isEmpty());
            var a = from.getUniqueId();
            var b = to.getUniqueId();
            assertFalse(network.canTransfer(a, b));
            assertTrue(network.setPowered(driver.getUniqueId(), true));
            assertEquals(40, network.calculateMaxTransfer(a, b));
            var transfer = network.transfer(new FluidTransfer(UUID.randomUUID(), a, b, fluid, false));
            while (!callbacks.isEmpty()) callbacks.remove().run();
            assertEquals(List.of(0, -1, 0), chunks);
            assertEquals(40, transfer.join().amountTransferred());
            assertEquals(40, to.fluids().getFluidInTank(0).getAmount());
            blocks.unload(id, -1, 0);
            assertFalse(network.canTransfer(a, b));
            blocks.registerBlock(from);
            blocks.registerBlock(driver);
            assertFalse(network.canTransfer(a, b));
            blocks.clear();
        }
    }
}
