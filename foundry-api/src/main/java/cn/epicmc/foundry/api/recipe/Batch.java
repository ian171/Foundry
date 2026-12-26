package cn.epicmc.foundry.api.recipe;

import cn.epicmc.foundry.api.fluid.FluidStack;
import cn.epicmc.foundry.api.item.ItemKey;
import org.bukkit.Material;
import java.util.*;

/** Immutable result of resolving one batch. Never re-roll a paid batch. */
public record Batch(Map<ItemKey, Integer> inputs, FluidStack fluidInput,
                    Map<ItemKey, Integer> outputs, FluidStack fluidOutput) {
    public Batch {
        inputs = checked(inputs);
        outputs = checked(outputs);
        Objects.requireNonNull(fluidInput);
        Objects.requireNonNull(fluidOutput);
        if (inputs.isEmpty() && fluidInput.isEmpty()) throw new IllegalArgumentException("Missing inputs");
    }

    private static Map<ItemKey, Integer> checked(Map<ItemKey, Integer> items) {
        var copy = Map.copyOf(items);
        if (copy.values().stream().anyMatch(n -> n <= 0)) throw new IllegalArgumentException("Invalid quantity");
        return copy;
    }

    public static Map<ItemKey, Integer> vanilla(Map<Material, Integer> items) {
        var result = new HashMap<ItemKey, Integer>();
        items.forEach((key, n) -> result.put(ItemKey.vanilla(key), n));
        return Map.copyOf(result);
    }

    public boolean available(Map<ItemKey, Integer> items, FluidStack fluid) {
        if (!fluidInput.isEmpty() && (!fluidInput.sameFluid(fluid)
                || fluidInput.getAmount() > fluid.getAmount())) return false;
        return inputs.entrySet().stream().allMatch(e -> items.getOrDefault(e.getKey(), 0) >= e.getValue());
    }

    @FunctionalInterface
    public interface Resolver {
        /** Return empty to decline. Do not mutate world or machine state. */
        Optional<Batch> resolve(Map<ItemKey, Integer> items, FluidStack fluid);
    }
}
