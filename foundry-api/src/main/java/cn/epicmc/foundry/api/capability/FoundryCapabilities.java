package cn.epicmc.foundry.api.capability;

import cn.epicmc.foundry.api.energy.EnergyHandler;
import cn.epicmc.foundry.api.fluid.FluidHandler;
import cn.epicmc.foundry.api.machine.Machine;
import cn.epicmc.foundry.api.thermal.HeatBuffer;
import cn.epicmc.foundry.api.thermal.Radiator;

/**
 * Standard capability keys for the Foundry framework.
 * <p>
 * These constants provide type-safe access to all core capabilities.
 * Third-party plugins can define their own capability keys.
 * <p>
 * <b>Usage Example:</b>
 * <pre>{@code
 * // Query a capability
 * Optional<EnergyHandler> handler =
 *     machine.getCapability(FoundryCapabilities.ENERGY, Direction.UP);
 *
 * // Check if supported
 * if (machine.hasCapability(FoundryCapabilities.FLUID)) {
 *     // Machine can handle fluids
 * }
 * }</pre>
 */
public final class FoundryCapabilities {

    private FoundryCapabilities() {
        throw new UnsupportedOperationException("Utility class");
    }

    public static final CapabilityKey<HeatBuffer> HEAT =
        CapabilityKey.of("foundry", "heat", HeatBuffer.class);
    public static final CapabilityKey<Radiator> RADIATOR =
        CapabilityKey.of("foundry", "radiator", Radiator.class);
    public static final CapabilityKey<EnergyHandler> ENERGY =
        CapabilityKey.of("foundry", "energy", EnergyHandler.class);
    public static final CapabilityKey<FluidHandler> FLUID =
        CapabilityKey.of("foundry", "fluid", FluidHandler.class);
    public static final CapabilityKey<Machine> MACHINE =
        CapabilityKey.of("foundry", "machine", Machine.class);
}
