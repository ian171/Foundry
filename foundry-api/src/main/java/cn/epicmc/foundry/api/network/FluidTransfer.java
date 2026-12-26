package cn.epicmc.foundry.api.network;

import cn.epicmc.foundry.api.fluid.FluidStack;
import java.util.UUID;

public record FluidTransfer(UUID requestId, UUID source, UUID destination, FluidStack fluid,
                            boolean simulate) implements TransferRequest<FluidStack> {
    public UUID getSourceId() { return source; }
    public UUID getDestinationId() { return destination; }
    public FluidStack getContent() { return fluid; }
    public boolean isSimulation() { return simulate; }
    public double getAmount() { return fluid.getAmount(); }
}
