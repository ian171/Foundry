package cn.epicmc.foundry.fluid;

import cn.epicmc.foundry.api.fluid.FluidMixture;
import cn.epicmc.foundry.api.fluid.FluidStack;
import org.bukkit.NamespacedKey;
import java.util.Collection;
import java.util.Map;

/** Compatibility entry point. API-only addons can use FluidMixture.create directly. */
public final class MixtureTank implements FluidMixture {
    private final FluidMixture delegate;

    public MixtureTank(long capacity) {
        delegate = FluidMixture.create(capacity);
    }

    public long capacity() { return delegate.capacity(); }
    public long total() { return delegate.total(); }
    public Map<NamespacedKey, FluidStack> contents() { return delegate.contents(); }
    public long fill(FluidStack fluid, boolean simulate) { return delegate.fill(fluid, simulate); }
    public FluidStack drain(NamespacedKey id, long amount, boolean simulate) {
        return delegate.drain(id, amount, simulate);
    }
    public void restore(Collection<FluidStack> saved) { delegate.restore(saved); }
}
