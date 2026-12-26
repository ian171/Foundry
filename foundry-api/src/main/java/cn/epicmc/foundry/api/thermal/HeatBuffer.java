package cn.epicmc.foundry.api.thermal;

import cn.epicmc.foundry.api.capability.Capability;
import cn.epicmc.foundry.api.item.ItemKey;
import cn.epicmc.foundry.api.machine.Machine;
import cn.epicmc.foundry.api.capability.Direction;
import cn.epicmc.foundry.api.registry.Registry;
import java.util.Objects;
import java.util.function.Consumer;
import static cn.epicmc.foundry.api.capability.FoundryCapabilities.HEAT;

/** Region-confined heat store and single-charge burner. All amounts are whole ql. */
public final class HeatBuffer implements Capability {
    public record Change(int before, int after, HeatSpec.Band previous, HeatSpec.Band current) {}
    public record State(int stored, int lossCarry, int yieldQl, int duration, int elapsed, int released) {
        public State {
            if (stored < 0 || lossCarry < 0 || lossCarry >= 1200 || yieldQl < 0 || duration < 0
                    || (yieldQl == 0) != (duration == 0) || elapsed < 0 || elapsed > duration
                    || released < 0 || (duration > 0 && released >= yieldQl)
                    || (long) released * duration > (long) yieldQl * elapsed
                    || (duration == 0 && released != 0))
                throw new IllegalArgumentException("Invalid heat or burn state");
        }
    }

    private final HeatSpec spec;
    private int stored, lossCarry, yieldQl, duration, elapsed, released;
    private Consumer<Change> listener = change -> {};

    public HeatBuffer(HeatSpec spec) { this.spec = Objects.requireNonNull(spec); }
    public HeatSpec spec() { return spec; }
    public int stored() { return stored; }
    public HeatSpec.Band band() { return spec.band(stored); }
    public boolean canProcess() {
        return stored >= spec.minimum() && (!spec.pauseOverheated() || stored <= spec.warningThrough());
    }
    public int remainingFuelHeat() { return yieldQl - released; }

    /** Called after actual heat changes on this region. Observers must not mutate the buffers or throw. */
    public void onChange(Consumer<Change> observer) { listener = Objects.requireNonNull(observer); }

    private void notifyChange(int before) {
        if (before != stored) listener.accept(new Change(before, stored, spec.band(before), band()));
    }

    public int insert(int amount, boolean simulate) {
        if (amount < 0) throw new IllegalArgumentException("Negative heat");
        int moved = Math.min(amount, spec.capacity() - stored);
        if (!simulate && moved > 0) {
            stored += moved;
            notifyChange(stored - moved);
        }
        return moved;
    }

    public int extract(int amount, boolean simulate) {
        if (amount < 0) throw new IllegalArgumentException("Negative heat");
        int moved = Math.min(amount, stored);
        if (!simulate && moved > 0) {
            stored -= moved;
            if (stored == 0) lossCarry = 0;
            notifyChange(stored + moved);
        }
        return moved;
    }

    /** Both endpoints must belong to the calling region. */
    public int transferTo(HeatBuffer target, int amount, boolean simulate) {
        if (amount < 0) throw new IllegalArgumentException("Negative transfer");
        if (target == this) return 0;
        int moved = target.insert(Math.min(stored, amount), true);
        if (!simulate && moved > 0) {
            stored -= moved;
            target.stored += moved;
            if (stored == 0) lossCarry = 0;
            notifyChange(stored + moved);
            target.notifyChange(target.stored - moved);
        }
        return moved;
    }

    /** Returns one accepted item or zero. The caller removes exactly that count from its fuel slot. */
    public int offerFuel(Registry<Fuel> registry, ItemKey item, boolean simulate) {
        if (duration != 0 || stored == spec.capacity()) return 0;
        var fuel = Fuel.resolve(registry, item).orElse(null);
        if (fuel == null) return 0;
        if (!simulate) start(fuel);
        return 1;
    }

    /** Consume one exact input from this machine. Paid recipe reservations remain locked. */
    public int igniteFromInput(Registry<Fuel> registry, Machine machine, ItemKey item, boolean simulate) {
        if (duration != 0 || stored == spec.capacity()
                || machine.getCapability(HEAT, Direction.UNKNOWN).orElse(null) != this) return 0;
        var fuel = Fuel.resolve(registry, item).orElse(null);
        if (fuel == null || machine.withdrawItem(item, 1, simulate) != 1) return 0;
        if (!simulate) start(fuel);
        return 1;
    }

    private void start(Fuel fuel) {
        yieldQl = fuel.heat();
        duration = fuel.ticks();
    }

    /** Advance one machine interval. Retain unreleased heat when storage is full. */
    public void advance(int ticks) {
        if (ticks <= 0) throw new IllegalArgumentException("Invalid tick interval");
        int before = stored;
        if (stored > 0) {
            long loss = lossCarry + (long) ticks * spec.lossPerMinute();
            stored -= (int) Math.min(stored, loss / 1200);
            lossCarry = stored == 0 ? 0 : (int) (loss % 1200);
        }
        if (duration > 0 && stored < spec.capacity()) {
            elapsed += Math.min(ticks, duration - elapsed);
            int due = (int) ((long) yieldQl * elapsed / duration) - released;
            int moved = Math.min(due, spec.capacity() - stored);
            stored += moved;
            released += moved;
            if (released == yieldQl) yieldQl = duration = elapsed = released = 0;
        }
        notifyChange(before);
    }

    public State snapshot() { return new State(stored, lossCarry, yieldQl, duration, elapsed, released); }

    public void restore(State state) {
        if (state.stored() > spec.capacity()) throw new IllegalArgumentException("Saved heat exceeds capacity");
        stored = state.stored();
        lossCarry = state.lossCarry();
        yieldQl = state.yieldQl();
        duration = state.duration();
        elapsed = state.elapsed();
        released = state.released();
    }
}
