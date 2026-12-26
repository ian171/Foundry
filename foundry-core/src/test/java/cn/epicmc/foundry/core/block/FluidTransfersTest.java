package cn.epicmc.foundry.core.block;

import cn.epicmc.foundry.api.capability.*;
import cn.epicmc.foundry.api.fluid.FluidStack;
import cn.epicmc.foundry.api.machine.MachineSpec;
import cn.epicmc.foundry.api.network.*;
import cn.epicmc.foundry.api.recipe.Recipe;
import cn.epicmc.foundry.machine.ProcessingMachine;
import cn.epicmc.foundry.network.PipeRoutes.*;
import cn.epicmc.foundry.storage.DatabaseManager;
import org.bukkit.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.*;
import java.util.logging.Logger;

import static cn.epicmc.foundry.api.capability.Direction.*;
import static cn.epicmc.foundry.api.capability.FoundryCapabilities.*;
import static cn.epicmc.foundry.api.capability.PortMode.*;
import static org.bukkit.Material.*;
import static org.junit.jupiter.api.Assertions.*;

class FluidTransfersTest {
    @TempDir Path dir;
    private final UUID worldId = UUID.randomUUID(), pump = UUID.randomUUID();
    private final NamespacedKey key = new NamespacedKey("test", "press");
    private final FluidStack copper = FluidStack.custom(new NamespacedKey("ll", "copper"), LAVA, 100);
    private final Map<UUID, ProcessingMachine> machines = new HashMap<>();
    private final Queue<Runnable> queue = new ArrayDeque<>();
    private DatabaseManager db;
    private FluidTransfers service;
    private ProcessingMachine source, target;
    private final Queue<Runnable> timers = new ArrayDeque<>();
    private int owner = -1;

    private final World world = (World) Proxy.newProxyInstance(World.class.getClassLoader(),
        new Class<?>[]{World.class}, (p, method, args) -> switch (method.getName()) {
            case "getUID" -> worldId;
            case "isChunkLoaded" -> { assertEquals(owner, args[0]); yield true; }
            default -> throw new UnsupportedOperationException(method.getName());
        });

    private void start() throws Exception {
        db = new DatabaseManager(dir.resolve("blocks.db"), Logger.getAnonymousLogger());
        service = new FluidTransfers(db, (at, task) -> queue.add(() -> {
            owner = at.x() >> 4;
            try { task.run(); } finally { owner = -1; }
        }), id -> Optional.ofNullable(machines.get(id)), timers::add);
    }

    private ProcessingMachine machine(int x, int z) {
        UUID id = UUID.randomUUID();
        var m = new ProcessingMachine(id, key, new Location(world, x, 60, z), new MachineSpec(20, 100, 5, 1));
        machines.put(id, m);
        service.routes.add(new Node(id, new Pos(worldId, x, 60, z), null, null));
        return m;
    }

    @BeforeEach void setUp() throws Exception {
        start();
        source = machine(14, 0);
        target = machine(16, 0);
        source.insert(IRON_INGOT, 1, false);
        source.tick(List.of(new Recipe(new NamespacedKey("test", "melt"), key, Map.of(IRON_INGOT, 1),
            FluidStack.EMPTY, Map.of(), copper, 0, 1)));
        connect();
    }

    private void connect() {
        service.routes.add(new Node(pump, new Pos(worldId, 15, 60, 0), Pipe.pump(EAST, 100).powered(true), null));
    }

    @AfterEach void stop() throws Exception {
        service.close();
        db.close();
    }

    private FluidTransfer request(boolean simulate) {
        return new FluidTransfer(UUID.randomUUID(), source.getUniqueId(), target.getUniqueId(), copper, simulate);
    }

    private void runAll() {
        while (!queue.isEmpty()) {
            var callback = queue.remove();
            callback.run();
            callback.run();
        }
    }

    private long output() { return source.fluids().getFluidInTank(1).getAmount(); }
    private long input() { return target.fluids().getFluidInTank(0).getAmount(); }

    @Test void restrictedPortsCannotBeBypassedByOtherOverloads() {
        source.configurePorts(new Ports(Map.of(EAST, INPUT, WEST, OUTPUT), Map.of(UP, INPUT, DOWN, OUTPUT)));
        var in = source.getCapability(FLUID, EAST).orElseThrow();
        assertTrue(in.drain(copper, false).isEmpty());
        assertTrue(in.drain(20, false).isEmpty());
        assertEquals(0, source.getCapability(FLUID, WEST).orElseThrow().fill(copper, false));
        assertTrue(source.getCapability(FLUID, UNKNOWN).isEmpty());
        assertTrue(source.getCapability(MACHINE, EAST).isEmpty());
        assertTrue(source.getCapability(ENERGY, NORTH).isEmpty());
        var energy = source.getCapability(ENERGY, UP).orElseThrow();
        assertEquals(3, energy.insert(3, false));
        assertFalse(energy.canExtract());
        assertEquals(0, energy.extract(2, false));
        assertEquals(0, source.getCapability(ENERGY, DOWN).orElseThrow().insert(1, false));
        var result = service.transfer(request(false));
        runAll();
        assertFalse(result.join().success());
        assertEquals(100, output());
    }

    @Test void simulationPartialFullAndReplay() {
        target.fluids().fill(copper.withAmount(25), false);
        var simulation = service.transfer(request(true));
        runAll();
        assertEquals(75, simulation.join().amountTransferred());
        assertEquals(100, output());
        assertEquals(25, input());
        assertTrue(db.transfers().isEmpty());
        var request = request(false);
        var real = service.transfer(request);
        var same = service.transfer(request);
        assertFalse(service.transfer(request(false)).join().success());
        runAll();
        assertEquals(75, real.join().amountTransferred());
        assertEquals(real.join(), same.join());
        assertEquals(real.join(), service.transfer(request).join());
        var full = service.transfer(request(false));
        runAll();
        assertFalse(full.join().success());
        assertEquals(25, output());
        assertEquals(100, input());
    }

    @Test void simulationIdCannotReportSuccessForAnUnexecutedCommit() {
        var probe = request(true);
        var simulation = service.transfer(probe);
        runAll();
        assertTrue(simulation.join().success());
        var reused = new FluidTransfer(probe.requestId(), probe.source(), probe.destination(), copper, false);
        assertFalse(service.transfer(reused).join().success());
        assertEquals(100, output());
        assertEquals(0, input());
    }

    @Test void sameCarrierDifferentIdentityIsRejected() {
        target.fluids().fill(FluidStack.custom(new NamespacedKey("ll", "tin"), LAVA, 5), false);
        var result = service.transfer(request(false));
        runAll();
        assertFalse(result.join().success());
        assertEquals(100, output());
        assertEquals(5, input());
    }

    @Test void concurrentPumpsCannotOverdraw() {
        var second = machine(14, 2);
        service.routes.add(new Node(UUID.randomUUID(), new Pos(worldId, 14, 60, 1),
            Pipe.pump(SOUTH, 100).powered(true), null));
        var a = service.transfer(request(false));
        var b = service.transfer(new FluidTransfer(UUID.randomUUID(), source.getUniqueId(),
            second.getUniqueId(), copper, false));
        runAll();
        assertEquals(100, a.join().amountTransferred() + b.join().amountTransferred());
        assertEquals(100, output() + input() + second.fluids().getFluidInTank(0).getAmount());
    }

    @Test void destinationChangesAfterPreview() {
        var transfer = service.transfer(request(false));
        queue.remove().run();
        queue.remove().run();
        assertEquals(100, service.pending().values().iterator().next().fluid().getAmount());
        target.fluids().fill(copper.withAmount(40), false);
        runAll();
        assertEquals(60, transfer.join().amountTransferred());
        assertEquals(40, output());
        assertEquals(100, input());
        assertTrue(db.transfers().isEmpty());
    }

    @Test void targetUnloadAndFullSourceLeaveRecoverableRemainder() {
        var transfer = service.transfer(request(false));
        queue.remove().run();
        queue.remove().run();
        service.routes.remove(target.getUniqueId());
        source.insert(IRON_INGOT, 1, false);
        source.tick(List.of(new Recipe(new NamespacedKey("test", "melt"), key, Map.of(IRON_INGOT, 1),
            FluidStack.EMPTY, Map.of(), copper.withAmount(30), 0, 1)));
        runAll();
        assertFalse(transfer.join().success());
        assertEquals(100, output());
        assertEquals(30, service.pending().values().iterator().next().fluid().getAmount());
        source.fluids().drain(30, false);
        service.recover(source);
        assertEquals(100, output());
        assertTrue(service.pending().isEmpty());
    }

    @Test void breakAndReconnectInvalidatesOldRoute() {
        var transfer = service.transfer(request(false));
        queue.remove().run();
        queue.remove().run();
        service.routes.remove(pump);
        connect();
        runAll();
        assertFalse(transfer.join().success());
        assertEquals(100, output());
        assertEquals(0, input());
        assertTrue(service.pending().isEmpty());
    }

    @Test void unloadBothAndRestartRefundsOriginalUuidOnce() throws Exception {
        var transfer = service.transfer(request(false));
        queue.remove().run();
        queue.remove().run();
        service.routes.remove(source.getUniqueId());
        service.routes.remove(target.getUniqueId());
        runAll();
        assertFalse(transfer.join().success());
        assertEquals(0, output());
        stop();
        start();
        var row = db.rows(worldId, 0, 0).getFirst();
        var restored = new ProcessingMachine(row.id(), key, source.getLocation(), new MachineSpec(20, 100, 5, 1));
        restored.loadSnapshot(row.payload());
        service.recover(machine(14, 0));
        assertEquals(1, service.pending().size());
        service.recover(restored);
        service.recover(restored);
        assertEquals(copper, restored.fluids().getFluidInTank(1));
        assertTrue(db.transfers().isEmpty());
        stop();
        start();
        assertTrue(service.pending().isEmpty());
        assertEquals(restored.snapshot(), db.rows(worldId, 0, 0).getFirst().payload());
    }

    @Test void timeoutBeforeDeliveryAndLateCallbackCannotDuplicate() {
        var transfer = service.transfer(request(false));
        queue.remove().run();
        queue.remove().run();
        assertEquals(0, output());
        var late = queue.remove();
        timers.remove().run();
        timers.remove().run();
        timers.remove().run();
        runAll();
        late.run();
        assertFalse(transfer.join().success());
        assertEquals(100, output());
        assertEquals(0, input());
        assertTrue(db.transfers().isEmpty());
    }

    @Test void shutdownLeavesDebitForRecoveryAndRejectsStaleDelivery() {
        var transfer = service.transfer(request(false));
        queue.remove().run();
        queue.remove().run();
        service.close();
        assertTrue(transfer.isDone());
        assertFalse(transfer.join().success());
        runAll();
        assertEquals(0, input());
        assertEquals(0, output());
        assertEquals(1, db.transfers().size());
    }

    @Test void invalidLegacyAmountsNeverSchedule() {
        for (double n : new double[]{0, -1, Double.NaN, Double.POSITIVE_INFINITY, 0.5, 101, 0x1p53}) {
            var request = new TransferRequest<FluidStack>() {
                public UUID getSourceId() { return source.getUniqueId(); }
                public UUID getDestinationId() { return target.getUniqueId(); }
                public boolean isSimulation() { return false; }
                public double getAmount() { return n; }
                public FluidStack getContent() { return copper; }
            };
            assertFalse(service.transfer(request).join().success());
        }
        assertTrue(queue.isEmpty());
    }
}
