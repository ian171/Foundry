# Foundry

Foundry is an early-stage Java 21 framework for building technology addons on
Paper. The plugin descriptor targets Minecraft 1.21.1. The project uses Paper
APIs directly. Folia support is experimental and needs live server testing.

## What works today

| Area | Current implementation |
| --- | --- |
| Registries | Static unit registries, dynamic item, block and fluid registries, lifecycle and annotation scanning |
| Custom blocks | Item ID lookup, placement factories, interaction hooks, break and explosion handling |
| Storage | SQLite snapshots of block identity, world coordinates, definition and operational state |
| API and utilities | Capability contracts, standard units, capacity helpers, immutable fluid stacks |
| Energy and fluids | Bounded EU storage, single-fluid tanks, [mixtures and shared solid/fluid volume](documentary/FLUIDS.md) |
| Machines | Region-local scheduling by chunk and interval, item and tank buffers, persisted progress |
| [Mechanical power](documentary/MECHANICAL.md) | Wind samples, hand cranks, sided shafts and overload protection for machines |
| Recipes | Dynamic registry, multi-item batches, optional fluid input and output, per-step energy cost |
| [Thermal API](documentary/THERMAL.md) | Opt-in heat buffers, registered fuels, processing thresholds and region-local water cooling |
| GUI and network | Initial form, session, node and network implementations |

Addons can request [pumped fluid transfers through directional ports](documentary/PIPES.md).
Automatic pipe transport, entity support and independent platform adapters are
still under development. The design documents describe some planned features.

## Build and install

Use the checked-in Gradle wrapper with JDK 21.

```sh
./gradlew test build
```

Copy `build/libs/Foundry-<version>.jar` into the server's `plugins/` directory.
The `-plain.jar` is not a deployable plugin. SQLite JDBC is bundled.
The build group and version come from [gradle.properties](gradle.properties).
The API compatibility constant is independent of the plugin build version.

## Try the ore washer

Install the main Foundry JAR and the separate
`examples/example-machine/build/libs/example-machine-<version>.jar`. Restart the
server. The command `/foundrywasher` requires `foundry.example.washer` (op by
default). Place the named crafting table. Right-click it with one plain coal,
a water bucket and one raw iron. The machine accepts 400 EU per coal and
returns the empty bucket. After 10 steps of 5 ticks each, right-click with
an empty main hand to collect 9 iron nuggets. One batch costs 100 EU and
250 mB of water. Breaking the demo block deletes its contents. Use a test world.

## Reloading addon content

Change `nuggets` (1–64) or `energy-per-step` (0–4000) in
`plugins/FoundryWasher/config.yml`, then run `/foundrywasher reload` with the
existing demo permission. Invalid YAML or out-of-range values leave the active
recipe unchanged. Try changing the yield mid-batch: the reserved batch keeps
its output and cost, the next one uses the new values.

See [registry reloads and migration](documentary/PROCESSING.md#registry-reloads) for the API.

## Processing API

See [the example addon](examples/example-machine/src/main/java/cn/epicmc/example/WasherPlugin.java).
Implement `MachineDefinition` on the block and provide a `MachineSpec` with
EU capacity, mB per tank, items per buffer and ticks per step. This opts into
the standard processor and supersedes the custom block factory. Register
`Recipe` values under their own IDs in `FoundryRegistries.RECIPES`. Keep recipe IDs stable for compatible updates so paused machines can resume.

On the owning region, `FoundryAPI.getMachine(location)` returns a loaded
machine. Energy and fluids are also available via `FoundryCapabilities`.
Amounts are integers. Pass `true` to simulate. Tank 0 accepts input and tank 1
supplies output. Use the exact item methods for stacks with metadata. Material-only methods access plain items.
Before processing begins, `withdrawInput` and `drainInput` recover unwanted feed.

Matching uses the lowest lexicographic recipe ID for the target definition.
The first paid step locks that recipe. Inputs remain in the machine until
completion. Missing energy, missing active recipes or full outputs pause the
batch without additional charges. Loaded chunks share one regional task per
interval. Unloading a chunk stops its tasks. No offline processing occurs.

## Addon integration

Declare `depend: [Foundry]` in the addon's `plugin.yml`. Compile against
`foundry-api/build/libs/foundry-api-<version>.jar` and the Paper API as
compile-only dependencies. Do not bundle a second copy of Foundry.
For local Maven development, run `./gradlew publishToMavenLocal` and use
`io.github.ian171:foundry-api:<version>` from `mavenLocal()`.

Foundry scans its own JAR and dependent plugin JARs at enable time, including
soft dependencies. Annotated classes need a no-argument constructor and may
be created before the addon's own enable callback. Keep constructors independent
of live world state. Match each annotation ID to the definition's ID.

For example, put these definitions in separate Java files with the indicated
imports. The item places a stone block with a custom identity.

```java
import cn.epicmc.foundry.api.annotations.Foundry;
import cn.epicmc.foundry.api.annotations.FoundryBlock;
import cn.epicmc.foundry.api.block.AbstractBlock;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;

@Foundry(namespace = "demo", id = "casing")
@FoundryBlock(material = Material.STONE)
public final class Casing extends AbstractBlock {
    public Casing() {
        super(new NamespacedKey("demo", "casing"), Material.STONE, "Casing");
    }
}
```

```java
import cn.epicmc.foundry.api.annotations.Foundry;
import cn.epicmc.foundry.api.annotations.FoundryItem;
import cn.epicmc.foundry.api.item.AbstractItem;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;

@Foundry(namespace = "demo", id = "casing_item")
@FoundryItem(material = Material.STONE, placesBlock = "demo:casing")
public final class CasingItem extends AbstractItem {
    public CasingItem() {
        super(new NamespacedKey("demo", "casing_item"), Material.STONE, "Casing");
    }
}
```

Give players the stack returned by `createItemStack(1)` on an
instance of the item definition. A vanilla stone stack lacks the persistent
`foundry:item_id` tag. An explicit `getBlockDefinition()` takes precedence
over the annotation. Placement factories must avoid side effects until
the placement succeeds. The framework invokes `@OnPlace` after registration.

## Storage and threading

The plugin reads `plugins/Foundry/blocks.db` into a chunk index at startup.
It queues placement and removal changes for batched SQLite writes every
second. Machines checkpoint on their processing interval. Chunk unload and clean shutdown snapshot the current state. A crash
can lose pending changes or state changes since the last snapshot. Stop the
server before copying the database for a backup.

Chunk restoration checks the physical material and retains records for
temporarily missing definitions. The default restored object is a
`SimpleBlockInstance`. Override `BlockFactory.restore` to rebuild a custom
instance while preserving its identity. Standard processors additionally persist
their item buffers, tanks, energy, recipe ID and progress in a versioned payload.
Existing block databases gain a payload column automatically. Arbitrary addon
NBT and custom capabilities are outside this format.

Access blocks from their owning region and inventories from the player
scheduler. Block identity and state getters must be safe to read at shutdown
without touching the world. Database workers handle immutable values only.

## Verification

The test suite covers registry initialization, fluid values, placement and
cancellation, region scheduling with test doubles, chunk restoration and
SQLite restarts. Before deploying, test with an addon on both Paper and Folia.
Check protected placement and break events, explosion exclusions, chunk reload,
server restart and simultaneous activity in distant regions.

## License

[GNU General Public License v3.0](LICENSE)
