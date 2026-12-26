# Pumped fluid transfers

Use the API jar at compile time and depend on Foundry at runtime. Foundry owns the
loaded graph, scheduling, and SQLite journal. Addons supply block definitions,
power signals, transfer cadence, endpoint selection and fluid identity. This
version transports fluids. Energy has sided capabilities but no pump transport.

## Register the blocks

Override `MachineDefinition.ports()` for standard processors. An omitted layout
preserves existing unsided access. A configured layout closes missing sides and
UNKNOWN and hides the unrestricted MACHINE capability from sided queries.
Directions are world-relative, seen from the machine. Direct Machine methods
are trusted region-local operations. Custom runtimes must enforce their own
capabilities and implement `refundFluid` to restore output without exceeding
capacity. Save all related state in snapshot/loadSnapshot. Simulation must be
pure and a failed mutation must be reversible by restoring the previous snapshot.

```java
@Override public Ports ports() {
    return new Ports(Map.of(Direction.WEST, PortMode.INPUT, Direction.EAST, PortMode.OUTPUT),
                     Map.of(Direction.UP, PortMode.INPUT));
}
```

Implement PipeDefinition on ordinary block definitions. Return one of these
values from `pipe(BlockInstance instance)` on placement and restore.

```java
Pipe straight = Pipe.junction(Direction.WEST, Direction.EAST);
Pipe tee = Pipe.junction(Direction.WEST, Direction.EAST, Direction.SOUTH);
Pipe pump = Pipe.pump(Direction.EAST, 100); // illustrative mB per request
```

For a different reach, use the Pipe constructor with two opposite openings,
outlet, positive range, mB limit and false. Reconstruct orientation from stable
definition data or the local block on restore. Pump power always starts off.
On each device's own region, resolve its UUID with FoundryAPI.getBlockId(location).
Publish changes from the pump region and refresh after each load.

```java
FluidNetwork network = FoundryAPI.fluidNetwork();
network.setPowered(pumpId, hasPower);
```

The first pump is directly against the source. Its back is the intake.
Up to 16 passive blocks, including bends and junctions, may follow by default.
Machines and pumps do not count. Each powered relay resets reach and the
smallest pump limit caps the request. A pump serves one real request at a time.
An addon chooses the destination and when to fire. The graph searches breadth
first in Direction order, without splitting a request. Only loaded, reciprocal
faces in one world connect. Detach, replacement or power changes invalidate
old paths. No chunk loading or cross-region block scans are needed.

## Submit and settle

```java
FluidStack offer = FluidStack.custom(new NamespacedKey("demo", "copper"), Material.LAVA, 80);
var request = new FluidTransfer(UUID.randomUUID(), sourceId, targetId, offer, false);
network.transfer(request).thenAccept(result -> {
    // Read result.amountTransferred() here. Schedule any world or entity work separately.
});
```

Never wait on a region thread. Topology queries report reachability and pump
limits only. Use a separate request with simulate=true to preview availability.
Legacy requests use positive integral mB up to 2^53 − 1, bounded by the offered
stack. Each legacy call gets a fresh ID. FluidTransfer deduplicates active calls
and the last 4096 completed submissions in memory. Use a unique ID per operation.
Do not blindly resubmit after a restart or cache eviction. Cancelling the returned
future does not cancel settlement.

The target previews capacity, the source rechecks and drains, and the target
rechecks and fills on their respective Folia region schedulers. A queued stage
expires after five seconds. Started mutations finish before the next step.
A positive amount means success, including partial delivery. Zero means no
delivery. Simulation reports the estimate only. Undelivered fluid returns to
the original output. During settlement, source debit equals delivered amount
plus outstanding fluid plus any refund already made.

Each mutation queues the machine snapshot and remaining debit in the same
SQLite transaction. The existing periodic flush interval still applies.
On interruption, the last committed debit is refunded on the original source's
regular checkpoint, even after restart. Full or incompatible outputs retain
the balance for a later checkpoint. Inspect `network.pending()` by request ID.
A destroyed source or a custom runtime without refund support leaves a balance
requiring operator reconciliation. Replacing a block never inherits that debt.
Back up blocks.db before upgrade and resolve balances before downgrading.
Older builds ignore transfers_v1. External effects outside machine snapshots
are outside this transaction.

The fluid graph uses immutable positions and synchronous lifecycle notifications
so unload immediately invalidates a route. Legacy SimpleNetworkNode users must
call invalidate() or unregister on unload/removal. Its async validity check no
longer calls World.isChunkLoaded.

## Server acceptance

On Folia 1.21.11, test the same full jar under Java 21 and 25. Confirm enable,
placement, a cross-region route with powered relays, power loss, source and
target unload, restart with a pending debit, balance recovery and clean disable.
The automated scheduler fixtures do not establish live Folia compatibility.
