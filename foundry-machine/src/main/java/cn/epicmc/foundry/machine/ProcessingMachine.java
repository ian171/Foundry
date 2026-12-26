package cn.epicmc.foundry.machine;

import cn.epicmc.foundry.api.block.BlockState;
import cn.epicmc.foundry.api.capability.*;
import cn.epicmc.foundry.api.energy.EnergyHandler;
import cn.epicmc.foundry.api.fluid.*;
import cn.epicmc.foundry.api.machine.*;
import cn.epicmc.foundry.api.recipe.Recipe;
import cn.epicmc.foundry.common.block.SimpleBlockInstance;
import cn.epicmc.foundry.energy.SimpleEnergyStorage;
import cn.epicmc.foundry.fluid.SimpleTank;
import cn.epicmc.foundry.recipe.RecipeMatcher;
import cn.epicmc.foundry.api.item.ItemKey;
import cn.epicmc.foundry.api.recipe.Batch;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;

import java.util.*;
import static cn.epicmc.foundry.api.capability.FoundryCapabilities.*;

/** Region-confined processor. Inputs stay reserved in the input buffer until completion. */
public class ProcessingMachine extends SimpleBlockInstance implements MachineRuntime {
    private final MachineSpec spec;
    private final SimpleEnergyStorage energy;
    private final SimpleTank feed;
    private final SimpleTank product;
    private final Map<ItemKey, Integer> inputs = new HashMap<>();
    private final Map<ItemKey, Integer> outputs = new HashMap<>();
    private NamespacedKey current;
    private Batch reserved;
    private long reservedCost;
    private int reservedSteps;
    private int progress;
    private MachineSnapshot previous;
    private String encoded;

    public ProcessingMachine(UUID id, NamespacedKey definition, Location at, MachineSpec spec) {
        super(id, definition, at, BlockState.IDLE);
        this.spec = spec;
        energy = new SimpleEnergyStorage(spec.energyCapacity());
        feed = new SimpleTank(spec.tankCapacity());
        product = new SimpleTank(spec.tankCapacity());
    }

    // External clients may only fill the input and drain the output.
    private final FluidHandler fluids = new FluidHandler() {
        public int getTanks() { return 2; }
        public FluidStack getFluidInTank(int tank) {
            return (Objects.checkIndex(tank, 2) == 0 ? feed : product).getFluidInTank(0);
        }
        public long getTankCapacity(int tank) {
            Objects.checkIndex(tank, 2);
            return spec.tankCapacity();
        }
        public long fill(FluidStack fluid, boolean simulate) {
            if (spec.sharedVolume() == null) return feed.fill(fluid, simulate);
            long limit = Math.min(fluid.getAmount(), sharedUsage().available());
            return limit == 0 ? 0 : feed.fill(fluid.withAmount(limit), simulate);
        }
        public FluidStack drain(long amount, boolean simulate) { return product.drain(amount, simulate); }
        public FluidStack drain(FluidStack fluid, boolean simulate) { return product.drain(fluid, simulate); }
    };

    public Optional<VolumeUsage> volumeUsage() {
        return spec.sharedVolume() == null ? Optional.empty() : Optional.of(sharedUsage());
    }

    private VolumeUsage sharedUsage() {
        var budget = spec.sharedVolume();
        long free = budget.remaining(feed.getFluidInTank(0).getAmount(), product.getFluidInTank(0).getAmount(),
            inputs, outputs);
        long extra = reserved == null ? 0 : budget.expansion(reserved);
        // A rolled but unpaid result may be waiting for the output buffer to be emptied.
        return new VolumeUsage(budget.capacity(), budget.capacity() - free,
            extra < 0 ? free : Math.min(free, extra));
    }

    private boolean fitsAfterConversion(Batch batch) {
        var budget = spec.sharedVolume();
        if (budget == null) return true;
        long extra = budget.expansion(batch);
        return extra >= 0 && extra <= budget.remaining(feed.getFluidInTank(0).getAmount(),
            product.getFluidInTank(0).getAmount(), inputs, outputs);
    }

    public EnergyHandler energy() { return energy; }
    public FluidHandler fluids() { return fluids; }
    public int interval() { return spec.interval(); }
    public int progress() { return progress; }
    public Optional<NamespacedKey> currentRecipe() { return Optional.ofNullable(current); }
    public Map<ItemKey, Integer> itemInputs() { return Map.copyOf(inputs); }
    public Map<ItemKey, Integer> itemOutputs() { return Map.copyOf(outputs); }
    public Set<CapabilityKey<?>> getCapabilities() { return Set.of(ENERGY, FLUID, MACHINE); }

    private Ports ports;

    public void configurePorts(Ports layout) { ports = layout; }

    @Override public long refundFluid(FluidStack fluid) {
        long amount = volumeUsage().map(v -> Math.min(v.available(), fluid.getAmount())).orElse(fluid.getAmount());
        return product.fill(fluid.withAmount(amount), false);
    }

    public <T extends Capability> Optional<T> getCapability(CapabilityKey<T> key, Direction side) {
        if (ports != null) {
            if (side == null || side == Direction.UNKNOWN) return Optional.empty();
            var mode = (key.equals(ENERGY) ? ports.energy() : ports.fluid()).getOrDefault(side, PortMode.CLOSED);
            if (mode == PortMode.CLOSED) return Optional.empty();
            if (key.equals(ENERGY)) return Optional.of(key.getType().cast(mode.restrict(energy)));
            if (key.equals(FLUID)) return Optional.of(key.getType().cast(mode.restrict(fluids)));
            return Optional.empty(); // Do not expose an unrestricted MACHINE via a sided query.
        }
        if (key.equals(ENERGY)) return Optional.of(key.getType().cast(energy));
        if (key.equals(FLUID)) return Optional.of(key.getType().cast(fluids));
        if (key.equals(MACHINE)) return Optional.of(key.getType().cast(this));
        return Optional.empty();
    }

    private static long count(Map<ItemKey, Integer> items) {
        return items.values().stream().mapToLong(Integer::longValue).sum();
    }

    private static Map<Material, Integer> plain(Map<ItemKey, Integer> items) {
        var result = new EnumMap<Material, Integer>(Material.class);
        items.forEach((key, amount) -> {
            if (key.plain()) result.put(key.carrier(), amount);
        });
        return Map.copyOf(result);
    }

    public Map<Material, Integer> inputs() { return plain(inputs); }
    public Map<Material, Integer> outputs() { return plain(outputs); }
    public int insert(Material type, int amount, boolean simulate) {
        return insertItem(ItemKey.vanilla(type), amount, simulate);
    }

    public int insertItem(ItemKey type, int amount, boolean simulate) {
        Objects.requireNonNull(type);
        if (amount < 0) throw new IllegalArgumentException("Invalid item");
        int accepted = (int) Math.min(amount, spec.itemCapacity() - count(inputs));
        if (spec.sharedVolume() != null)
            accepted = (int) Math.min(accepted, sharedUsage().available() / spec.sharedVolume().volumeOf(type));
        if (!simulate && accepted > 0) inputs.merge(type, accepted, Integer::sum);
        return accepted;
    }

    public int extract(Material type, int amount, boolean simulate) {
        return extractItem(ItemKey.vanilla(type), amount, simulate);
    }

    public int extractItem(ItemKey type, int amount, boolean simulate) {
        if (amount < 0) throw new IllegalArgumentException("Negative quantity");
        int taken = Math.min(amount, outputs.getOrDefault(Objects.requireNonNull(type), 0));
        if (!simulate && taken > 0) remove(outputs, type, taken);
        return taken;
    }

    public int withdrawInput(Material type, int amount, boolean simulate) {
        return withdrawItem(ItemKey.vanilla(type), amount, simulate);
    }

    public int withdrawItem(ItemKey type, int amount, boolean simulate) {
        if (amount < 0) throw new IllegalArgumentException("Negative quantity");
        if (progress > 0) return 0;
        int taken = Math.min(amount, inputs.getOrDefault(Objects.requireNonNull(type), 0));
        if (!simulate && taken > 0) {
            remove(inputs, type, taken);
            clearReservation();
        }
        return taken;
    }

    public FluidStack drainInput(long amount, boolean simulate) {
        if (amount < 0) throw new IllegalArgumentException("Negative quantity");
        if (progress > 0) return FluidStack.EMPTY;
        var moved = feed.drain(amount, simulate);
        if (!simulate && !moved.isEmpty()) clearReservation();
        return moved;
    }

    private void clearReservation() {
        current = null;
        reserved = null;
        reservedCost = 0;
        reservedSteps = 0;
    }

    private void reserve(Recipe recipe, Batch batch) {
        reserved = batch;
        current = recipe.id();
        if (reservedSteps == 0) {
            reservedCost = recipe.energyPerStep();
            reservedSteps = recipe.steps();
        }
    }

    private static void remove(Map<ItemKey, Integer> items, ItemKey type, int amount) {
        int left = items.get(type) - amount;
        if (left == 0) items.remove(type);
        else items.put(type, left);
    }

    public void setEnabled(boolean enabled) {
        setState(enabled ? BlockState.IDLE : BlockState.DISABLED);
    }

    public void tick(Collection<Recipe> recipes) {
        if (getState() == BlockState.DISABLED || getState() == BlockState.ERROR) return;
        var fluid = feed.getFluidInTank(0);
        if (current == null && inputs.isEmpty() && fluid.isEmpty()) {
            setState(BlockState.IDLE);
            return;
        }
        Recipe recipe;
        Batch batch;
        if (current == null) {
            var match = RecipeMatcher.resolve(recipes, getDefinitionId(), inputs, fluid);
            if (match.isEmpty()) {
                setState(BlockState.IDLE);
                return;
            }
            recipe = match.get().recipe();
            batch = match.get().batch();
        } else {
            recipe = recipes.stream().filter(r -> r.id().equals(current)
                && r.machine().equals(getDefinitionId())).findFirst().orElse(null);
            if (recipe == null || (reserved == null && recipe.resolver() != null)
                    || (reservedSteps == 0 && progress >= recipe.steps())) {
                setState(BlockState.PAUSED);
                return;
            }
            // Version 1 snapshots only stored the static recipe ID.
            batch = reserved != null ? reserved : new Batch(Batch.vanilla(recipe.inputs()),
                recipe.fluidInput(), Batch.vanilla(recipe.outputs()), recipe.fluidOutput());
        }
        // Pin a rolled result even when the output buffer is temporarily full.
        // A player can still withdraw uncharged inputs before the first step.
        if (recipe.resolver() != null && (count(batch.outputs()) > spec.itemCapacity()
                || batch.fluidOutput().getAmount() > spec.tankCapacity()
                || (spec.sharedVolume() != null && spec.sharedVolume().expansion(batch) < 0))) {
            setState(BlockState.ERROR);
            return;
        }
        // A reload can replace a recipe without changing its ID. Never combine a
        // reserved output with the replacement's cheaper or shorter processing terms.
        if (recipe.resolver() != null || reserved != null) reserve(recipe, batch);
        if (!batch.available(inputs, fluid)
            || count(outputs) + count(batch.outputs()) > spec.itemCapacity()
            || !fitsAfterConversion(batch)
            || product.fill(batch.fluidOutput(), true) != batch.fluidOutput().getAmount()
            || energy.getStored() < (reservedSteps == 0 ? recipe.energyPerStep() : reservedCost)) {
            setState(BlockState.PAUSED);
            return;
        }

        reserve(recipe, batch);
        energy.extract(reservedCost, false);
        setState(BlockState.ACTIVE);
        if (++progress < reservedSteps) return;

        batch.inputs().forEach((type, amount) -> remove(inputs, type, amount));
        feed.drain(batch.fluidInput(), false);
        batch.outputs().forEach((type, amount) -> outputs.merge(type, amount, Integer::sum));
        product.fill(batch.fluidOutput(), false);
        progress = 0;
        clearReservation();
        setState(BlockState.IDLE);
    }

    public String snapshot() {
        if (previous == null || previous.energy() != energy.getStored()
                || !previous.feed().equals(feed.getFluidInTank(0))
                || !previous.product().equals(product.getFluidInTank(0))
                || previous.progress() != progress || previous.state() != getState()
                || previous.cost() != reservedCost || previous.steps() != reservedSteps
                || !Objects.equals(previous.reserved(), reserved)
                || !Objects.equals(previous.recipe(), current)
                || !previous.inputs().equals(inputs) || !previous.outputs().equals(outputs)) {
            previous = new MachineSnapshot(energy.getStored(), feed.getFluidInTank(0), product.getFluidInTank(0),
                itemInputs(), itemOutputs(), current, progress, getState(), reserved, reservedCost, reservedSteps);
            encoded = previous.encode();
        }
        return encoded;
    }

    public void loadSnapshot(String data) {
        MachineSnapshot saved = MachineSnapshot.decode(data);
        if (saved.energy() > spec.energyCapacity() || saved.feed().getAmount() > spec.tankCapacity()
                || saved.product().getAmount() > spec.tankCapacity()
                || count(saved.inputs()) > spec.itemCapacity() || count(saved.outputs()) > spec.itemCapacity()) {
            throw new IllegalArgumentException("Machine capacity smaller than saved contents");
        }
        var budget = spec.sharedVolume();
        if (budget != null) {
            long free = budget.remaining(saved.feed().getAmount(), saved.product().getAmount(),
                saved.inputs(), saved.outputs());
            long extra = saved.reserved() == null ? 0 : budget.expansion(saved.reserved());
            if (free < 0 || (saved.progress() > 0 && (extra < 0 || extra > free)))
                throw new IllegalArgumentException("Shared volume too small for saved contents or active batch");
        }
        previous = null;
        energy.extract(Long.MAX_VALUE, false);
        energy.insert(saved.energy(), false);
        feed.drain(Long.MAX_VALUE, false);
        feed.fill(saved.feed(), false);
        product.drain(Long.MAX_VALUE, false);
        product.fill(saved.product(), false);
        inputs.clear();
        inputs.putAll(saved.inputs());
        outputs.clear();
        outputs.putAll(saved.outputs());
        current = saved.recipe();
        reserved = saved.reserved();
        reservedCost = saved.cost();
        reservedSteps = saved.steps();
        progress = saved.progress();
        setState(saved.state());
    }
}
