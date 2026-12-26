package cn.epicmc.foundry.api.machine;

import cn.epicmc.foundry.api.block.BlockInstance;
import cn.epicmc.foundry.api.capability.Capability;
import cn.epicmc.foundry.api.capability.CapabilityProvider;
import cn.epicmc.foundry.api.energy.EnergyHandler;
import cn.epicmc.foundry.api.fluid.FluidHandler;
import cn.epicmc.foundry.api.fluid.FluidStack;
import cn.epicmc.foundry.api.item.ItemKey;
import cn.epicmc.foundry.api.recipe.Batch;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import java.util.Map;
import java.util.Optional;

/** Use only on the owning region. Item operations return the actual quantity moved. */
public interface Machine extends BlockInstance, CapabilityProvider, Capability {
    /** Material-only views expose plain items only. Use these methods for exact variants. */
    default Map<ItemKey, Integer> itemInputs() { return Batch.vanilla(inputs()); }
    default Map<ItemKey, Integer> itemOutputs() { return Batch.vanilla(outputs()); }
    default int insertItem(ItemKey key, int amount, boolean simulate) {
        return key.plain() ? insert(key.carrier(), amount, simulate) : 0;
    }
    default int extractItem(ItemKey key, int amount, boolean simulate) {
        return key.plain() ? extract(key.carrier(), amount, simulate) : 0;
    }
    default int withdrawItem(ItemKey key, int amount, boolean simulate) {
        return key.plain() ? withdrawInput(key.carrier(), amount, simulate) : 0;
    }

    /** Empty for machines with independent buffers. */
    default Optional<VolumeUsage> volumeUsage() { return Optional.empty(); }

    EnergyHandler energy();
    FluidHandler fluids();
    Map<Material, Integer> inputs();
    Map<Material, Integer> outputs();
    int insert(Material type, int amount, boolean simulate);
    int extract(Material type, int amount, boolean simulate);
    /** Feed can be recovered before a batch starts. Paid batches reserve their inputs. */
    int withdrawInput(Material type, int amount, boolean simulate);
    FluidStack drainInput(long amount, boolean simulate);
    int progress();
    Optional<NamespacedKey> currentRecipe();
    void setEnabled(boolean enabled);
}
