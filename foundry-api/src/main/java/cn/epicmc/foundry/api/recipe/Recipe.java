package cn.epicmc.foundry.api.recipe;

import cn.epicmc.foundry.api.fluid.FluidStack;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import java.util.Map;
import java.util.Objects;

/** One batch. Machine is the target block definition key. */
public record Recipe(NamespacedKey id, NamespacedKey machine, Map<Material, Integer> inputs,
                     FluidStack fluidInput, Map<Material, Integer> outputs, FluidStack fluidOutput,
                     long energyPerStep, int steps, Batch.Resolver resolver) {
    public Recipe(NamespacedKey id, NamespacedKey machine, Map<Material, Integer> inputs,
                  FluidStack fluidInput, Map<Material, Integer> outputs, FluidStack fluidOutput,
                  long energyPerStep, int steps) {
        this(id, machine, inputs, fluidInput, outputs, fluidOutput, energyPerStep, steps, null);
    }

    public static Recipe dynamic(NamespacedKey id, NamespacedKey machine, long cost, int steps,
                                 Batch.Resolver resolver) {
        return new Recipe(id, machine, Map.of(), FluidStack.EMPTY, Map.of(), FluidStack.EMPTY,
            cost, steps, Objects.requireNonNull(resolver));
    }

    public Recipe {
        Objects.requireNonNull(id);
        Objects.requireNonNull(machine);
        Objects.requireNonNull(fluidInput);
        Objects.requireNonNull(fluidOutput);
        inputs = checked(inputs);
        outputs = checked(outputs);
        if (resolver != null && (!inputs.isEmpty() || !outputs.isEmpty() || !fluidInput.isEmpty() || !fluidOutput.isEmpty()))
            throw new IllegalArgumentException("Cannot combine a resolver with static ingredients");
        if (resolver == null && inputs.isEmpty() && fluidInput.isEmpty()) throw new IllegalArgumentException("Missing inputs");
        if (resolver == null && outputs.isEmpty() && fluidOutput.isEmpty()) throw new IllegalArgumentException("Missing outputs");
        if (energyPerStep < 0 || steps <= 0) throw new IllegalArgumentException("Invalid processing cost");
    }

    private static Map<Material, Integer> checked(Map<Material, Integer> items) {
        items = Map.copyOf(items);
        items.forEach((type, count) -> {
            if (type == Material.AIR || count <= 0) throw new IllegalArgumentException("Invalid ingredient");
        });
        return items;
    }
}
