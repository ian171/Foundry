package cn.epicmc.foundry.api.network;

import cn.epicmc.foundry.api.fluid.FluidStack;
import java.util.Map;
import java.util.UUID;

public interface FluidNetwork extends TransferHandler<FluidStack> {
    /** Update a loaded pump from its owner region. */
    boolean setPowered(UUID pump, boolean powered);
    record Pending(UUID source, FluidStack fluid) {}
    /** Request ID to outstanding debit, including refunds waiting for the source. */
    Map<UUID, Pending> pending();
}
