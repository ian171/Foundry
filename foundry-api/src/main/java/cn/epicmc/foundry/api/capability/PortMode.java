package cn.epicmc.foundry.api.capability;

import cn.epicmc.foundry.api.energy.EnergyHandler;
import cn.epicmc.foundry.api.fluid.FluidHandler;
import cn.epicmc.foundry.api.fluid.FluidStack;

public enum PortMode {
    CLOSED, INPUT, OUTPUT, BOTH;

    public boolean accepts() { return this == INPUT || this == BOTH; }
    public boolean supplies() { return this == OUTPUT || this == BOTH; }

    public FluidHandler restrict(FluidHandler delegate) {
        if (this == BOTH) return delegate;
        return new FluidHandler() {
            public int getTanks() { return delegate.getTanks(); }
            public FluidStack getFluidInTank(int tank) { return delegate.getFluidInTank(tank); }
            public long getTankCapacity(int tank) { return delegate.getTankCapacity(tank); }
            public long fill(FluidStack fluid, boolean simulate) {
                return accepts() ? delegate.fill(fluid, simulate) : 0;
            }
            public FluidStack drain(long amount, boolean simulate) {
                return supplies() ? delegate.drain(amount, simulate) : FluidStack.EMPTY;
            }
            public FluidStack drain(FluidStack fluid, boolean simulate) {
                return supplies() ? delegate.drain(fluid, simulate) : FluidStack.EMPTY;
            }
        };
    }

    public EnergyHandler restrict(EnergyHandler delegate) {
        if (this == BOTH) return delegate;
        return new EnergyHandler() {
            public long getStored() { return delegate.getStored(); }
            public long getCapacity() { return delegate.getCapacity(); }
            public boolean canInsert() { return accepts() && delegate.canInsert(); }
            public boolean canExtract() { return supplies() && delegate.canExtract(); }
            public long insert(long amount, boolean simulate) {
                return accepts() ? delegate.insert(amount, simulate) : 0;
            }
            public long extract(long amount, boolean simulate) {
                return supplies() ? delegate.extract(amount, simulate) : 0;
            }
        };
    }
}
