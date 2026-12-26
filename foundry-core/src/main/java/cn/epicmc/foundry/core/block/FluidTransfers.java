package cn.epicmc.foundry.core.block;

import cn.epicmc.foundry.api.block.BlockInstance;
import cn.epicmc.foundry.api.block.BlockState;
import cn.epicmc.foundry.api.fluid.FluidStack;
import cn.epicmc.foundry.api.machine.MachineRuntime;
import cn.epicmc.foundry.api.network.*;
import cn.epicmc.foundry.network.PipeRoutes;
import cn.epicmc.foundry.network.PipeRoutes.*;
import cn.epicmc.foundry.storage.DatabaseManager;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.*;

import static cn.epicmc.foundry.api.capability.FoundryCapabilities.FLUID;

/** Only immutable data crosses region boundaries. Each mutation checkpoints a machine
 * and the remaining debit together. A recovered debit can only go back to its source. */
final class FluidTransfers implements FluidNetwork {
    private static final NetworkType TYPE = new NetworkType() {
        public NamespacedKey getId() { return new NamespacedKey("foundry", "fluid"); }
        public String getDisplayName() { return "Fluid"; }
    };

    final PipeRoutes routes = new PipeRoutes();
    private final DatabaseManager store;
    private final BiConsumer<Pos, Runnable> schedule;
    private final Function<UUID, Optional<BlockInstance>> lookup;
    private final Map<UUID, Pending> ledger = new ConcurrentHashMap<>();
    private final Map<UUID, Set<UUID>> bySource = new ConcurrentHashMap<>();
    private final Set<Runnable> waiting = ConcurrentHashMap.newKeySet();
    private final Executor timer;
    private record Submission(FluidTransfer request, CompletableFuture<TransferResult> result) {}
    private final Map<UUID, Submission> active = new HashMap<>();
    private final Map<UUID, Submission> recent = new LinkedHashMap<>();
    private final Set<UUID> busy = new HashSet<>();
    private volatile boolean closed;

    FluidTransfers(DatabaseManager store, BiConsumer<Pos, Runnable> schedule,
                   Function<UUID, Optional<BlockInstance>> lookup) {
        this(store, schedule, lookup, CompletableFuture.delayedExecutor(5, TimeUnit.SECONDS));
    }

    FluidTransfers(DatabaseManager store, BiConsumer<Pos, Runnable> schedule,
                   Function<UUID, Optional<BlockInstance>> lookup, Executor timer) {
        this.timer = timer;
        this.store = store;
        this.schedule = schedule;
        this.lookup = lookup;
        store.transfers().forEach((id, data) -> track(id, decode(data)));
    }

    private void track(UUID id, Pending debit) {
        boolean done = debit.fluid().isEmpty();
        if (done) ledger.remove(id);
        else ledger.put(id, debit);
        bySource.compute(debit.source(), (source, ids) -> {
            if (ids == null) ids = ConcurrentHashMap.newKeySet();
            if (done) ids.remove(id);
            else ids.add(id);
            return ids.isEmpty() ? null : ids;
        });
    }

    public NetworkType getNetworkType() { return TYPE; }
    public Map<UUID, Pending> pending() { return Map.copyOf(ledger); }
    public boolean setPowered(UUID id, boolean powered) { return !closed && routes.power(id, powered); }
    public boolean canTransfer(UUID from, UUID to) { return calculateMaxTransfer(from, to) > 0; }
    public double calculateMaxTransfer(UUID from, UUID to) {
        var route = closed ? null : routes.find(from, to);
        return route == null ? 0 : route.limit();
    }

    private static CompletableFuture<TransferResult> reject(String reason) {
        return CompletableFuture.completedFuture(TransferResult.failure(reason));
    }

    public CompletableFuture<TransferResult> transfer(TransferRequest<FluidStack> request) {
        var fluid = request.getContent();
        if (fluid == null || fluid.isEmpty()) return reject("Empty fluid");
        double amount = request.getAmount();
        if (!(amount > 0 && amount < 0x1p53 && amount == Math.rint(amount)) || (long) amount > fluid.getAmount())
            return reject("Expected exact positive mB within the offered stack");
        UUID id = request instanceof FluidTransfer f ? f.requestId() : UUID.randomUUID();
        UUID source = request.getSourceId(), target = request.getDestinationId();
        boolean simulate = request.isSimulation();
        if (id == null || source == null || target == null) return reject("Missing identity");
        var result = new CompletableFuture<TransferResult>();
        var submission = new Submission(new FluidTransfer(id, source, target,
            fluid.withAmount((long) amount), simulate), result);
        Route route;
        List<UUID> pumps;
        synchronized (this) {
            if (closed) return reject("Offline");
            var prior = active.getOrDefault(id, recent.get(id));
            if (prior != null) return prior.request.equals(submission.request)
                ? prior.result.copy() : reject("Request ID reused for a different operation");
            if (ledger.containsKey(id)) return reject("Outstanding refund");
            route = routes.find(source, target);
            if (route == null) return reject("No powered route");
            pumps = simulate ? List.of() : route.path().stream()
                .filter(n -> n.pipe() != null && n.pipe().outlet() != null).map(Node::id).toList();
            if (pumps.stream().anyMatch(busy::contains)) return reject("Pump busy");
            busy.addAll(pumps);
            active.put(id, submission);
        }
        var offer = fluid.withAmount(Math.min((long) amount, route.limit()));
        var first = route.path().getFirst();
        var last = route.path().getLast();
        // Preview capacity first. Drain only what the destination advertised.
        at(last, machine -> {
            if (!usable(machine, route)) return 0L;
            return machine.getCapability(FLUID, route.to()).map(h -> h.fill(offer, true)).orElse(0L);
        }).thenCompose(space -> {
            check(space, offer);
            if (space == 0) return CompletableFuture.completedFuture(FluidStack.EMPTY);
            return at(first, machine -> {
                if (!usable(machine, route)) return FluidStack.EMPTY;
                var port = machine.getCapability(FLUID, route.from()).orElse(null);
                if (port == null) return FluidStack.EMPTY;
                var wanted = offer.withAmount(space);
                var preview = port.drain(wanted, true);
                if (preview.isEmpty() || !preview.sameFluid(wanted) || preview.getAmount() > space)
                    return FluidStack.EMPTY;
                if (simulate) return preview;
                return mutate(machine, id, () -> {
                    var taken = port.drain(preview, false);
                    if (!taken.equals(preview)) throw new IllegalStateException("Inconsistent drain");
                    return new Pending(source, taken);
                }).fluid();
            });
        }).thenCompose(taken -> {
            if (taken.isEmpty() || simulate) return CompletableFuture.completedFuture(taken.getAmount());
            return at(last, machine -> {
                if (!usable(machine, route)) return 0L;
                var port = machine.getCapability(FLUID, route.to()).orElse(null);
                if (port == null) return 0L;
                var left = mutate(machine, id, () -> {
                    long accepted = port.fill(taken, false);
                    check(accepted, taken);
                    return new Pending(source, taken.withAmount(taken.getAmount() - accepted));
                });
                return taken.getAmount() - left.fluid().getAmount();
            });
        }).handle((moved, error) -> {
            if (error != null) return TransferResult.failure("Transfer interrupted: " + error.getMessage());
            if (moved == 0) return TransferResult.failure("No delivery");
            return moved == amount ? TransferResult.success(moved) : TransferResult.partial(moved, "Partial delivery");
        }).thenCompose(outcome -> {
            if (!ledger.containsKey(id)) return CompletableFuture.completedFuture(outcome);
            return at(first, machine -> {
                refund(machine, id);
                return outcome;
            }).exceptionally(error -> outcome);
        }).whenComplete((outcome, failure) -> {
            var answer = failure == null ? outcome : TransferResult.failure(failure.toString());
            synchronized (this) {
                busy.removeAll(pumps);
                active.remove(id);
                recent.put(id, submission);
                if (recent.size() > 4096) recent.remove(recent.keySet().iterator().next());
            }
            result.complete(answer);
        });
        return result.copy();
    }

    private static void check(long amount, FluidStack offered) {
        if (amount < 0 || amount > offered.getAmount()) throw new IllegalStateException("Invalid fill amount");
    }

    private boolean usable(MachineRuntime machine, Route route) {
        return routes.intact(route) && machine.getState() != BlockState.ERROR && machine.getState() != BlockState.DISABLED;
    }

    private <T> CompletableFuture<T> at(Node node, Function<MachineRuntime, T> action) {
        var future = new CompletableFuture<T>();
        var claimed = new AtomicBoolean();
        // Expiry can only cancel a queued callback, never a running mutation.
        Runnable expire = () -> {
            if (claimed.compareAndSet(false, true)) future.completeExceptionally(new TimeoutException());
        };
        waiting.add(expire);
        future.whenComplete((value, error) -> waiting.remove(expire));
        if (closed) {
            expire.run();
            return future;
        }
        try {
            schedule.accept(node.at(), () -> {
                if (!claimed.compareAndSet(false, true)) return;
                try {
                    if (closed || routes.get(node.id()) != node
                            || !(lookup.apply(node.id()).orElse(null) instanceof MachineRuntime machine)
                            || !machine.isLoaded()) throw new IllegalStateException("Detached endpoint");
                    future.complete(action.apply(machine));
                } catch (RuntimeException e) {
                    future.completeExceptionally(e);
                }
            });
            timer.execute(expire);
        } catch (RuntimeException e) {
            if (claimed.compareAndSet(false, true)) future.completeExceptionally(e);
        }
        return future;
    }

    private Pending mutate(MachineRuntime machine, UUID id, Supplier<Pending> operation) {
        String before = machine.snapshot();
        try {
            Pending remaining = operation.get();
            var row = new DatabaseManager.Row(BlockManager.position(machine.getLocation()), machine.getUniqueId(),
                machine.getDefinitionId().toString(), machine.getState().name(), machine.snapshot());
            boolean done = remaining.fluid().isEmpty();
            store.settle(row, id, done ? null : encode(remaining));
            track(id, remaining);
            return remaining;
        } catch (RuntimeException failure) {
            machine.loadSnapshot(before);
            throw failure;
        }
    }

    /** Called on the source region after restore and during regular checkpoints. */
    void recover(MachineRuntime machine) {
        var ids = bySource.get(machine.getUniqueId());
        if (ids == null) return;
        ids.forEach(id -> {
            synchronized (this) {
                if (active.containsKey(id)) return;
            }
            refund(machine, id);
        });
    }

    private void refund(MachineRuntime machine, UUID id) {
        var debit = ledger.get(id);
        if (debit == null || !machine.getUniqueId().equals(debit.source())) return;
        mutate(machine, id, () -> {
            long returned = machine.refundFluid(debit.fluid());
            check(returned, debit.fluid());
            return new Pending(debit.source(), debit.fluid().withAmount(debit.fluid().getAmount() - returned));
        });
    }

    void close() {
        closed = true;
        waiting.forEach(Runnable::run);
    }

    private static String encode(Pending debit) {
        var f = debit.fluid();
        return debit.source() + "|" + f.getType().name() + "|" + f.getAmount() + "|" + (f.isCustom() ? f.id() : "");
    }

    private static Pending decode(String data) {
        var fields = data.split("[|]", -1);
        var material = Material.valueOf(fields[1]);
        long amount = Long.parseLong(fields[2]);
        var fluid = fields[3].isEmpty() ? FluidStack.of(material, amount)
            : FluidStack.custom(NamespacedKey.fromString(fields[3]), material, amount);
        if (fluid.isEmpty() || fields.length != 4) throw new IllegalArgumentException("Invalid debit");
        return new Pending(UUID.fromString(fields[0]), fluid);
    }
}
