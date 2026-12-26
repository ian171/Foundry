package cn.epicmc.foundry.api.fluid;

import cn.epicmc.foundry.api.item.ItemKey;
import cn.epicmc.foundry.api.machine.VolumeBudget;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;

import java.io.*;
import java.util.*;
import java.util.function.Supplier;
import java.util.function.LongSupplier;

/**
 * Mutable vessel confined to its owning region. All quantities are integral mB.
 * Simulation never changes state or notifies the caller.
 */
public interface FluidMixture {
    static FluidMixture create(long capacity) { return create(capacity, () -> {}); }

    /** Called once after a committed change. The listener must not mutate the vessel or throw. */
    static FluidMixture create(long capacity, Runnable onChange) {
        if (capacity < 0) throw new IllegalArgumentException("Negative capacity");
        return new DefaultMixture(() -> capacity, onChange);
    }

    /**
     * A custom machine can share space with its own solid inventory. The supplier must
     * read the current solids on the owning region. Admit solids via budget.acceptedItems.
     */
    static FluidMixture shared(VolumeBudget budget, Supplier<Map<ItemKey, Integer>> solids, Runnable onChange) {
        Objects.requireNonNull(budget);
        Objects.requireNonNull(solids);
        return new DefaultMixture(() -> budget.remaining(0, solids.get()), onChange);
    }

    long capacity();
    long total();
    default long remaining() { return capacity() - total(); }
    Map<NamespacedKey, FluidStack> contents();
    long fill(FluidStack fluid, boolean simulate);
    FluidStack drain(NamespacedKey id, long amount, boolean simulate);
    void restore(Collection<FluidStack> components);

    default long amount(NamespacedKey id) {
        return contents().getOrDefault(id, FluidStack.EMPTY).getAmount();
    }

    /** Fraction in [0,1]. For exact recipe comparisons use amount and total. */
    default double fraction(NamespacedKey id) {
        return total() == 0 ? 0 : (double) amount(id) / total();
    }

    /** Stable component ordering keeps identical snapshots equal across restarts. */
    default String snapshot() {
        var bytes = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(bytes)) {
            out.writeInt(1);
            var parts = contents().values().stream()
                .sorted(Comparator.comparing(part -> part.id().toString())).toList();
            out.writeInt(parts.size());
            for (var part : parts) {
                out.writeUTF(part.getType().name());
                out.writeUTF(part.isCustom() ? part.id().toString() : "");
                out.writeLong(part.getAmount());
            }
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
        return Base64.getEncoder().encodeToString(bytes.toByteArray());
    }

    /** Restore under the current capacity. A missing addon must not erase a saved fluid ID. */
    default void loadSnapshot(String data) {
        List<FluidStack> components = new ArrayList<>();
        try (var in = new DataInputStream(new ByteArrayInputStream(Base64.getDecoder().decode(data)))) {
            if (in.readInt() != 1) throw new IOException("Unsupported mixture format");
            int count = in.readInt();
            if (count < 0 || count > in.available() / 12) throw new IOException("Invalid component count");
            for (int i = 0; i < count; i++) {
                var type = Material.valueOf(in.readUTF());
                String key = in.readUTF();
                long amount = in.readLong();
                if (key.isEmpty()) {
                    components.add(FluidStack.of(type, amount));
                } else {
                    var id = NamespacedKey.fromString(key);
                    if (id == null || !key.equals(id.toString())) throw new IOException("Invalid fluid ID");
                    components.add(FluidStack.custom(id, type, amount));
                }
            }
            if (in.available() != 0) throw new IOException("Trailing mixture data");
        } catch (IOException ex) {
            throw new IllegalArgumentException("Invalid mixture snapshot", ex);
        }
        restore(components);
    }
}

final class DefaultMixture implements FluidMixture {
    private final LongSupplier limit;
    private final Map<NamespacedKey, FluidStack> contents = new HashMap<>();
    private long total;

    private final Runnable onChange;

    DefaultMixture(LongSupplier limit, Runnable onChange) {
        this.onChange = Objects.requireNonNull(onChange);
        this.limit = limit;
    }

    public long capacity() {
        long capacity = limit.getAsLong();
        if (capacity < total) throw new IllegalStateException("Solids exceed shared capacity");
        return capacity;
    }

    public long amount(NamespacedKey id) {
        return contents.getOrDefault(id, FluidStack.EMPTY).getAmount();
    }
    public long total() { return total; }
    public Map<NamespacedKey, FluidStack> contents() { return Map.copyOf(contents); }

    public long fill(FluidStack fluid, boolean simulate) {
        if (fluid.isEmpty()) return 0;
        var existing = contents.get(fluid.id());
        if (existing != null && !existing.sameFluid(fluid)) return 0;
        long moved = Math.min(remaining(), fluid.getAmount());
        if (!simulate && moved > 0) {
            contents.put(fluid.id(), fluid.withAmount(moved + (existing == null ? 0 : existing.getAmount())));
            total += moved;
            onChange.run();
        }
        return moved;
    }

    public FluidStack drain(NamespacedKey id, long amount, boolean simulate) {
        if (amount < 0) throw new IllegalArgumentException("Negative amount");
        var fluid = contents.get(id);
        if (fluid == null || amount == 0) return FluidStack.EMPTY;
        long moved = Math.min(amount, fluid.getAmount());
        if (!simulate) {
            if (moved == fluid.getAmount()) contents.remove(id);
            else contents.put(id, fluid.withAmount(fluid.getAmount() - moved));
            total -= moved;
            onChange.run();
        }
        return fluid.withAmount(moved);
    }

    /** Validate the entire saved composition before changing a live vessel. */
    public void restore(Collection<FluidStack> saved) {
        long capacity = limit.getAsLong();
        if (capacity < 0) throw new IllegalArgumentException("Solids exceed shared capacity");
        var checked = new DefaultMixture(() -> capacity, () -> {});
        for (var part : saved) {
            if (part.isEmpty() || checked.contents.containsKey(part.id())
                    || checked.fill(part, false) != part.getAmount())
                throw new IllegalArgumentException("Invalid composition");
        }
        if (contents.equals(checked.contents)) return;
        contents.clear();
        contents.putAll(checked.contents);
        total = checked.total();
        onChange.run();
    }
}
