package cn.epicmc.foundry.api.fluid;

import cn.epicmc.foundry.api.registry.Registry;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;

import java.util.Objects;

/** Immutable fluid quantity. AIR and zero amounts share the empty stack. */
public final class FluidStack {
    public static final FluidStack EMPTY = new FluidStack(Material.AIR, null, 0);

    private final Material type;
    private final NamespacedKey id;
    private final long amount;

    private FluidStack(Material type, NamespacedKey id, long amount) {
        this.id = id;
        this.type = type;
        this.amount = amount;
    }

    public static FluidStack of(Material type, long amount) {
        Objects.requireNonNull(type, "type");
        if (amount < 0) {
            throw new IllegalArgumentException("Fluid amount cannot be negative");
        }
        return amount == 0 || type == Material.AIR ? EMPTY : new FluidStack(type, null, amount);
    }

    /** Resolve a registered type without a second copy of the ID in its definition. */
    public static FluidStack registered(Registry<FluidDefinition> fluids, NamespacedKey id, long amount) {
        FluidDefinition definition = fluids.get(id)
            .orElseThrow(() -> new IllegalArgumentException("Unknown fluid: " + id));
        return custom(id, definition.carrier(), amount);
    }

    /** The material is a display carrier, never a substitute for the custom identity. */
    public static FluidStack custom(NamespacedKey id, Material carrier, long amount) {
        Objects.requireNonNull(id);
        Objects.requireNonNull(carrier);
        if (carrier == Material.AIR || amount < 0) throw new IllegalArgumentException("Invalid fluid");
        return amount == 0 ? EMPTY : new FluidStack(carrier, id, amount);
    }

    public NamespacedKey id() { return id == null ? type.getKey() : id; }
    public boolean isCustom() { return id != null; }

    public boolean sameFluid(FluidStack other) {
        return type == other.type && Objects.equals(id, other.id);
    }

    public Material getType() {
        return type;
    }

    public long getAmount() {
        return amount;
    }

    public boolean isEmpty() {
        return amount == 0;
    }

    public FluidStack withAmount(long amount) {
        return id == null ? of(type, amount) : custom(id, type, amount);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof FluidStack stack && sameFluid(stack) && amount == stack.amount;
    }

    @Override
    public int hashCode() {
        return Objects.hash(type, id, amount);
    }
}
