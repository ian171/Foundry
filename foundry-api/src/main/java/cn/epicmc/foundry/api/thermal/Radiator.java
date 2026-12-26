package cn.epicmc.foundry.api.thermal;

import cn.epicmc.foundry.api.capability.Capability;
import cn.epicmc.foundry.api.fluid.FluidStack;
import org.bukkit.Material;
import java.util.*;

/** One cooling budget shared by all local targets, independent of tick interval. */
public final class Radiator implements Capability {
    private static final int SCALE = 1000 * 1200;
    public record State(int waterMb, int activeTicks, int carry, int cursor) {
        public State {
            if (waterMb < 0 || activeTicks < 0 || carry < 0 || carry >= SCALE || cursor < 0
                    || (waterMb == 0 && (activeTicks != 0 || carry != 0)))
                throw new IllegalArgumentException("Invalid radiator state");
        }
    }

    private final RadiatorSpec spec;
    private int water, activeTicks, carry, cursor;
    private boolean powered;

    public Radiator(RadiatorSpec spec) { this.spec = Objects.requireNonNull(spec); }
    public RadiatorSpec spec() { return spec; }
    public int waterMb() { return water; }
    public void setPowered(boolean powered) { this.powered = powered; }
    public boolean ready() { return water > 0 && (!spec.requiresPower() || powered); }

    /** A custom fluid displayed as water is not coolant. Top-ups do not reset the lifetime. */
    public int fill(FluidStack fluid, boolean simulate) {
        if (fluid.isCustom() || fluid.getType() != Material.WATER) return 0;
        int moved = (int) Math.min(fluid.getAmount(), spec.capacityMb() - water);
        if (!simulate) water += moved;
        return moved;
    }

    /** Only pass targets owned by this region. Idle periods do not accumulate cooling credit. */
    public long advance(int ticks, Collection<HeatBuffer> candidates) {
        if (ticks < 1) throw new IllegalArgumentException("Invalid tick interval");
        if (!ready()) return 0;
        var targets = candidates.stream().distinct().filter(t -> t.stored() > 0).toList();
        if (targets.isEmpty()) return 0;
        int active = spec.lifetimeTicks() == 0 ? ticks : Math.min(ticks, spec.lifetimeTicks() - activeTicks);
        long rate = (long) water * spec.qlPerBucketMinute();
        // Split before multiplying by elapsed ticks to avoid overflow.
        long fractional = carry + (rate % SCALE) * active;
        long budget = (rate / SCALE) * active + fractional / SCALE;
        carry = (int) (fractional % SCALE);
        if (spec.lifetimeTicks() > 0) {
            activeTicks += active;
            if (activeTicks == spec.lifetimeTicks()) water = activeTicks = carry = 0;
        }

        long removed = 0;
        if (budget == 0) return 0;
        // First satisfy targets below an equal share. Rotate the remaining whole
        // quanta in the original spatial order, even when the budget is just 1 ql.
        int pending = targets.size();
        for (var target : targets.stream().sorted(Comparator.comparingInt(HeatBuffer::stored)).toList()) {
            if (target.stored() > (budget - removed) / pending) break;
            removed += target.extract(target.stored(), false);
            pending--;
        }
        if (pending == 0) return removed;
        long share = (budget - removed) / pending;
        long bonus = (budget - removed) % pending;
        int start = cursor % targets.size();
        for (int i = 0; i < targets.size(); i++) {
            int index = (start + i) % targets.size();
            var target = targets.get(index);
            if (target.stored() == 0) continue;
            long amount = share;
            if (bonus > 0) {
                amount++;
                bonus--;
                cursor = (index + 1) % targets.size();
            }
            removed += target.extract((int) amount, false);
        }
        return removed;
    }

    public State snapshot() { return new State(water, activeTicks, carry, cursor); }

    /** Live power is intentionally re-sampled after restore. */
    public void restore(State state) {
        if (state.waterMb() > spec.capacityMb()
                || (spec.lifetimeTicks() == 0 ? state.activeTicks() != 0 : state.activeTicks() >= spec.lifetimeTicks()))
            throw new IllegalArgumentException("Saved coolant exceeds configured limits");
        water = state.waterMb();
        activeTicks = state.activeTicks();
        carry = state.carry();
        cursor = state.cursor();
        powered = false;
    }
}
