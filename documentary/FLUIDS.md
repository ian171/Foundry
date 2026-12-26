# Fluid definitions, mixtures and machine volume

Addons can use these types with only foundry-api and Paper on their compile classpath.
Amounts and solid displacement are whole mB (1000 mB per bucket). Display units and
game-specific conversions belong to the addon.

## Register a fluid

```java
var fluids = FoundryAPI.getRegistryManager().getMutableRegistry(FoundryRegistries.FLUIDS);
var copper = new NamespacedKey("demo", "copper");
var molten = new NamespacedKey("demo", "molten");
fluids.register(copper, new FluidDefinition(Material.LAVA, "Copper", 0xe57738,
    Set.of(molten), Map.of()));
FluidStack pour = FluidStack.registered(fluids, copper, 200);
```

Register once per ID. The registry key owns identity. Create a separate definition
object for each fluid. Tags and string properties use namespaced keys. Keep a stable
carrier for each persisted ID. The registered factory rejects unknown IDs. The low-level
custom factory remains available for existing recipes and recovery without addon metadata.

## Share a crucible with solids

```java
var budget = new VolumeBudget(2000, 100, Map.of(new NamespacedKey("demo", "ore"), 300L));
var solids = new HashMap<ItemKey, Integer>();
var mix = FluidMixture.shared(budget, () -> solids, () -> markDirty());
long accepted = mix.fill(pour, true);
if (accepted == pour.getAmount()) mix.fill(pour, false);
int count = budget.acceptedItems(mix.total(), solids, oreKey, 4);
if (count > 0) {
    solids.merge(oreKey, count, Integer::sum);
    markDirty();
}
```

Run both simulation and commit on the owning region. The addon owns the solids map,
must respect acceptedItems and must persist its contents. For a standalone vessel use
FluidMixture.create(capacity). The optional callback runs once after each actual
fluid change. It must not throw or modify the vessel. Use amount(id) and total()
for exact alloy rules, fraction(id) for a display ratio, and drain(id, amount, simulate)
to withdraw only one component.

Save snapshot() inside the custom machine payload. When restoring, validate the solids
and loadSnapshot into a candidate vessel before replacing live machine state. The
snapshot stores component identity, carrier and quantity, not capacity or metadata.
Invalid or oversized compositions leave the vessel unchanged. The legacy MixtureTank
delegates to the same implementation.

## Standard processors

Pass the policy as the fifth MachineSpec argument to enable a common budget across
both item buffers and both tanks. The four-argument constructor retains independent
limits. Item count and per-tank limits still apply. Custom items use custom IDs,
plain ones use their material keys. Unlisted items use the positive default volume.

machine.volumeUsage() reports occupied, reserved and available mB. A 2000 mB furnace
with 1200 mB of copper and two 300 mB ores accepts at most 200 mB more liquid.
Conversions reclaim consumed volume before checking output space. Expanding batches
reserve their extra volume against later inserts. A blocked batch cannot spend energy.
The budget is recomputed on restore, so no storage format change is required. Reject
capacity reductions that would strand existing contents or paid batches.

Standard processors retain single-fluid input and product tanks. Use the mixture API
in a custom machine for multi-component alloys. This module does not register new
vanilla world fluids or implement automatic transport.
