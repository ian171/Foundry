package cn.epicmc.foundry.api.machine;

import cn.epicmc.foundry.api.block.BlockState;
import cn.epicmc.foundry.api.recipe.Recipe;
import java.util.Collection;

/** A region-ticked machine. The interval must be positive and stable for this instance.
 * Snapshot must be world-independent, non-empty, and safe during shutdown. */
public interface MachineRuntime extends Machine {
    /** Restore an outstanding debit to its output, respecting capacity. */
    default long refundFluid(cn.epicmc.foundry.api.fluid.FluidStack fluid) { return 0; }

    int interval();
    void tick(Collection<Recipe> recipes);
    void setState(BlockState state);
    String snapshot();
    void loadSnapshot(String payload);
}
