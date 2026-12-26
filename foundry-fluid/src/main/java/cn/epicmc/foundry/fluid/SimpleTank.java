package cn.epicmc.foundry.fluid;

import cn.epicmc.foundry.api.fluid.FluidHandler;
import cn.epicmc.foundry.api.fluid.FluidStack;
import java.util.Objects;

public final class SimpleTank implements FluidHandler {
    private final long capacity;
    private FluidStack contents = FluidStack.EMPTY;

    public SimpleTank(long capacity) {
        if (capacity < 0) throw new IllegalArgumentException("Negative tank capacity");
        this.capacity = capacity;
    }

    public int getTanks() { return 1; }
    public synchronized FluidStack getFluidInTank(int tank) {
        Objects.checkIndex(tank, 1);
        return contents;
    }

    public long getTankCapacity(int tank) {
        Objects.checkIndex(tank, 1);
        return capacity;
    }

    public synchronized long fill(FluidStack resource, boolean simulate) {
        if (resource.isEmpty() || (!contents.isEmpty() && !contents.sameFluid(resource))) return 0;
        long accepted = Math.min(resource.getAmount(), capacity - contents.getAmount());
        if (!simulate) contents = resource.withAmount(contents.getAmount() + accepted);
        return accepted;
    }

    public synchronized FluidStack drain(long amount, boolean simulate) {
        if (amount < 0) throw new IllegalArgumentException("Negative drain");
        long taken = Math.min(amount, contents.getAmount());
        FluidStack result = contents.withAmount(taken);
        if (!simulate) contents = contents.withAmount(contents.getAmount() - taken);
        return result;
    }

    public synchronized FluidStack drain(FluidStack resource, boolean simulate) {
        return contents.sameFluid(resource) ? drain(resource.getAmount(), simulate) : FluidStack.EMPTY;
    }
}
