# Extending machines

Use the API on the owning region. Keep the eight-argument Recipe constructor for plain materials. Material-only operations intentionally cannot consume or extract custom variants.

## Exact items and dynamic recipes

Capture the item once with ItemKey.capture(stack) and pass the quantity separately to Machine.insertItem. Respect the returned accepted count. The key contains the carrier, optional Foundry ID and a serialized one-item copy. Select inputs by customId when cosmetic changes are irrelevant, but reserve the exact key from the input map. To return captured items, call restore on the key and set the extracted count. For an ID-only output key, resolve its definition through ITEMS and call createItemStack instead.

```java
var ore = new NamespacedKey("demo", "ore");
var metal = new NamespacedKey("demo", "molten_metal");
var recipe = Recipe.dynamic(new NamespacedKey("demo", "smelt"), furnaceId, 5, 20,
    (items, feed) -> items.keySet().stream()
        .filter(k -> ore.equals(k.customId()))
        .min(Comparator.comparing(ItemKey::data))
        .map(k -> new Batch(Map.of(k, 1), FluidStack.EMPTY,
            Map.of(), FluidStack.custom(metal, Material.LAVA, 200))));
FoundryAPI.getRegistryManager().getMutableRegistry(FoundryRegistries.RECIPES)
    .register(recipe.id(), recipe);
```

Resolvers receive immutable inputs. Return Optional.empty() for a mismatch. A batch can produce a random amount, bonus items or no drops. Never mutate inventories inside a resolver. A feasible dynamic result is pinned even if output is blocked or energy is low. Withdrawing an unpaid input releases that selection. Paid batches reserve inputs until completion. Keep recipe IDs stable. Reserved batches pin duration and cost as well as inputs and outputs.

## Fluids and machine extensions

SimpleTank still rejects mixing. A custom fluid matches only the same ID and carrier. Use a stable carrier for each ID. MixtureTank in foundry-fluid is an opt-in vessel for custom runtimes. Use contents() to inspect component amounts and restore(savedComponents) to validate and replace the whole mixture. Use a single unit per vessel. Alloys, temperature and mixing rules belong to the addon.

Override MachineDefinition.createMachine for both placement and reload. Return the supplied standard processor or a MachineRuntime with the requested UUID, definition and position. Use a stable positive interval. The scheduler invokes tick on the owning region. Keep snapshot pure, fast and independent of Bukkit world access, including at shutdown. Version custom payloads and implement loadSnapshot, including any mixture components. The standard processor saves its own input and output tanks, not arbitrary addon vessels.

## Registry reloads

Parse the addon configuration into new, immutable definitions before publication.
The callback stages complete slices for one namespace. Supply every entry you want
to keep in each selected registry, including any annotation registrations there.

```java
var manager = FoundryAPI.getRegistryManager();
manager.reload("demo", update -> {
    update.set(FoundryRegistries.BLOCKS, Map.of(furnace.getId(), furnace));
    update.set(FoundryRegistries.ITEMS, Map.of(ore.getId(), ore));
    update.set(FoundryRegistries.RECIPES, Map.of(recipe.id(), recipe));
});
```

- Omit a registry to keep it intact. Supply an empty map to clear only this namespace.
  The namespace is a scope, not an authorization check. Use a unique namespace per addon.
- The editor checks IDs, types, duplicate values, existing block carrier/kind and
  final item/recipe references before one publication. Do not edit the live registry
  or mutate existing definitions in the callback. Exceptions discard the staged maps.
  A concurrent commit raises ConcurrentModificationException. Rebuild from fresh data before retrying.
- Existing handles observe the new snapshot. Each keys/values result is immutable.
  Separate reads may straddle a publication. Each changed registry advances revision()
  even when the number of definitions stays constant. An already running tick may finish on the previous snapshot.
- For one entry, use register (insert only), replace or unregister (existing key only).
  Use reload for linked changes and bulk loads. Static registries cannot be reloaded.
- Unknown block IDs keep their saved rows. A later registration schedules retries on
  the owning regions of affected loaded chunks. No terrain is generated. Existing live
  instances retain their factory settings until unloaded. Removing the definition
  suspends scheduled machine ticks until the ID returns. Do not reuse a removed ID for
  a different block. Migrate saved data explicitly before changing carriers or capacities.
- Removing a recipe pauses a reserved batch without additional charges. Restoring the
  same ID for that machine resumes it. Leave retiring IDs available until paid work finishes.
  Custom MachineRuntime implementations own their batch policies.

## Migration

Back up blocks.db before upgrading. The standard processor reads v1, v2 and v3.
Idle machines still write v2. A reserved batch with pinned energy cost and steps
writes v3, which older builds cannot read. Legacy batches lack these terms and use
the first matching recipe after restore. Keep the original configuration until
they resume. Test item metadata and chunk unload on a real Paper/Folia server before deployment.
