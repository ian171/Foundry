package cn.epicmc.foundry.api.machine;

import cn.epicmc.foundry.api.item.ItemKey;
import cn.epicmc.foundry.api.recipe.Batch;
import org.bukkit.NamespacedKey;
import java.util.Map;

/**
 * Immutable shared volume policy, in mB. Key overrides use the custom ID first,
 * or the vanilla material key for an item without a custom ID.
 */
public record VolumeBudget(long capacity, long defaultItemVolume, Map<NamespacedKey, Long> itemVolumes) {
    public VolumeBudget {
        itemVolumes = Map.copyOf(itemVolumes);
        if (capacity < 0 || defaultItemVolume <= 0 || itemVolumes.values().stream().anyMatch(v -> v <= 0))
            throw new IllegalArgumentException("Negative capacity or non-positive item volume");
    }

    public long volumeOf(ItemKey key) {
        if (itemVolumes.isEmpty()) return defaultItemVolume;
        var id = key.customId() == null ? key.carrier().getKey() : key.customId();
        return itemVolumes.getOrDefault(id, defaultItemVolume);
    }

    /** Return the remaining mB, or -1 for over-capacity, without overflowing long. */
    public long remaining(long fluid, Map<ItemKey, Integer> solids) {
        if (fluid < 0) throw new IllegalArgumentException("Negative fluid volume");
        if (fluid > capacity) return -1;
        return subtract(capacity - fluid, solids);
    }

    private long subtract(long free, Map<ItemKey, Integer> solids) {
        for (var entry : solids.entrySet()) {
            int count = entry.getValue();
            if (count < 0) throw new IllegalArgumentException("Negative item count");
            long volume = volumeOf(entry.getKey());
            if (count > free / volume) return -1;
            free -= count * volume;
        }
        return free;
    }

    /** Simulate inserting whole items alongside an existing mixture and solid inventory. */
    public int acceptedItems(long fluid, Map<ItemKey, Integer> solids, ItemKey key, int requested) {
        if (requested < 0) throw new IllegalArgumentException("Negative item count");
        return (int) Math.min(requested, Math.max(0, remaining(fluid, solids)) / volumeOf(key));
    }

    /** Count both buffers and both tanks. A full vessel may still convert inputs in place. */
    public long remaining(long feed, long product, Map<ItemKey, Integer> inputs, Map<ItemKey, Integer> outputs) {
        if (product < 0) throw new IllegalArgumentException("Negative product volume");
        long free = remaining(feed, inputs);
        return product > free ? -1 : subtract(free - product, outputs);
    }

    /** Additional headroom needed at completion. A negative result means the batch cannot fit. */
    public long expansion(Batch batch) {
        long before = remaining(batch.fluidInput().getAmount(), batch.inputs());
        long after = remaining(batch.fluidOutput().getAmount(), batch.outputs());
        return before < 0 || after < 0 ? -1 : Math.max(0L, before - after);
    }
}
