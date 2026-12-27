package cn.epicmc.foundry.api;

import cn.epicmc.foundry.api.mechanical.MechanicalPort;
import cn.epicmc.foundry.api.registry.RegistryManager;
import com.google.common.annotations.Beta;

import java.util.concurrent.atomic.AtomicReference;
import java.util.Optional;
import java.util.List;
import java.util.UUID;
import cn.epicmc.foundry.api.block.BlockIdentity;
import java.util.function.Function;
import org.bukkit.Location;
import org.bukkit.Bukkit;
import cn.epicmc.foundry.api.capability.Direction;
import cn.epicmc.foundry.api.registry.FoundryRegistries;
import cn.epicmc.foundry.api.structure.StructurePattern;
import cn.epicmc.foundry.api.structure.StructurePattern.*;
import cn.epicmc.foundry.api.block.BlockInstance;
import cn.epicmc.foundry.api.machine.Machine;
import cn.epicmc.foundry.api.network.FluidNetwork;

/**
 * Main API entry point for the Foundry framework.
 * <p>
 * This class provides access to all core Foundry systems:
 * <ul>
 *   <li>Registry Manager - Access to all registries</li>
 *   <li>Block Manager - Block instance management</li>
 *   <li>Capability System - Capability queries</li>
 * </ul>
 * <p>
 * <b>Thread Safety:</b> Observe the region requirements of each world query.
 * The initialization uses atomic operations to prevent race conditions.
 * <p>
 * <b>Usage Example:</b>
 * <pre>{@code
 * // Get registry manager
 * RegistryManager manager = FoundryAPI.getRegistryManager();
 *
 * // Access a registry
 * Registry<EnergyUnit> energyUnits =
 *     manager.getRegistry(FoundryRegistries.ENERGY_UNITS);
 * }</pre>
 */
@Beta
public final class FoundryAPI {

    /**
     * API version for compatibility checking.
     */
    public static final String API_VERSION = "1.0.0";

    /**
     * Thread-safe holder for the registry manager.
     */
    private static final AtomicReference<RegistryManager> registryManager =
        new AtomicReference<>();

    private static volatile Function<Location, Optional<MechanicalPort>> mechanical = at -> Optional.empty();

    /** Internal runtime binding. */
    public static void bindMechanicalLookup(Function<Location, Optional<MechanicalPort>> provider) {
        mechanical = provider;
    }

    /** Resolve on the owning region. Reacquire after unload or replacement. */
    public static Optional<MechanicalPort> getMechanicalPort(Location at) {
        return mechanical.apply(at);
    }

    private static volatile Function<Location, Optional<BlockInstance>> lookup = at -> Optional.empty();

    /** Internal runtime binding. */
    public static void bindBlockLookup(Function<Location, Optional<BlockInstance>> provider) {
        lookup = provider;
    }

    @FunctionalInterface
    public interface ChunkBlockLookup {
        List<BlockIdentity> get(UUID world, int chunkX, int chunkZ);
    }

    private static volatile ChunkBlockLookup chunkLookup = (world, x, z) -> List.of();

    /** Internal runtime binding. */
    public static void bindChunkBlockLookup(ChunkBlockLookup provider) {
        chunkLookup = java.util.Objects.requireNonNull(provider);
    }

    /** On the owning region, read both IDs from one lookup without loading terrain. */
    public static Optional<BlockIdentity> getBlockIdentity(Location at) {
        return lookup.apply(at).map(block -> new BlockIdentity(at.getWorld().getUID(),
            at.getBlockX(), at.getBlockY(), at.getBlockZ(), block.getUniqueId(), block.getDefinitionId()));
    }

    /** On the owning region, snapshot the live chunk index. No disk access or chunk loads. */
    public static List<BlockIdentity> getLoadedBlocks(UUID world, int chunkX, int chunkZ) {
        return List.copyOf(chunkLookup.get(world, chunkX, chunkZ));
    }

    /** Resolve the placed instance on its region, including passive pipes and pumps. */
    public static Optional<java.util.UUID> getBlockId(Location at) {
        return lookup.apply(at).map(BlockInstance::getUniqueId);
    }

    /** Query a loaded machine on the location's owning region thread. */
    public static Optional<Machine> getMachine(Location at) {
        return lookup.apply(at).filter(Machine.class::isInstance).map(Machine.class::cast);
    }

    private static volatile FluidNetwork network;

    public static void bindFluidNetwork(FluidNetwork service) { network = service; }

    public static FluidNetwork fluidNetwork() {
        var current = network;
        if (current == null) throw new IllegalStateException("Fluid network is offline");
        return current;
    }

    /**
     * Check on the anchor region, without loading chunks or scheduling other regions.
     * NOT_OWNED without a cell means the anchor itself is outside this region.
     * The result describes this call only. Recheck before using the structure.
     */
    public static Result checkStructure(Location anchor, Direction facing, StructurePattern pattern) {
        var world = java.util.Objects.requireNonNull(anchor.getWorld(), "Missing anchor world");
        anchor.checkFinite();
        int x = anchor.getBlockX(), y = anchor.getBlockY(), z = anchor.getBlockZ();
        if (!Bukkit.isOwnedByCurrentRegion(world, x >> 4, z >> 4))
            return new Result(Status.NOT_OWNED, Optional.empty(), Optional.empty());
        if (!world.isChunkLoaded(x >> 4, z >> 4))
            return new Result(Status.UNLOADED, Optional.empty(), Optional.empty());

        var definitions = getRegistryManager().getRegistry(FoundryRegistries.BLOCKS);
        return pattern.evaluate(facing, offset -> {
            int bx, by, bz;
            try {
                bx = Math.addExact(x, offset.x());
                by = Math.addExact(y, offset.y());
                bz = Math.addExact(z, offset.z());
            } catch (ArithmeticException overflow) {
                return new Unavailable(Status.OUT_OF_BOUNDS);
            }
            if (by < world.getMinHeight() || by >= world.getMaxHeight())
                return new Unavailable(Status.OUT_OF_BOUNDS);
            if (!Bukkit.isOwnedByCurrentRegion(world, bx >> 4, bz >> 4))
                return new Unavailable(Status.NOT_OWNED);
            if (!world.isChunkLoaded(bx >> 4, bz >> 4))
                return new Unavailable(Status.UNLOADED);

            var material = world.getBlockAt(bx, by, bz).getType();
            var instance = lookup.apply(new Location(world, bx, by, bz));
            var id = instance.map(BlockInstance::getDefinitionId);
            if (instance.isPresent() && (!instance.get().isValid()
                    || id.flatMap(definitions::get).filter(def -> def.getBaseMaterial() == material).isEmpty()))
                return new Unavailable(Status.STALE_INSTANCE);
            return new Sample(material, id);
        });
    }

    private FoundryAPI() {
        throw new UnsupportedOperationException("Utility class");
    }

    /**
     * Get the registry manager.
     * <p>
     * The registry manager provides access to all registries in the framework.
     * <p>
     * <b>Thread Safety:</b> This method is thread-safe and can be called from
     * multiple threads simultaneously.
     *
     * @return The registry manager
     * @throws IllegalStateException if Foundry is not initialized
     */
    public static RegistryManager getRegistryManager() {
        RegistryManager manager = registryManager.get();
        if (manager == null) {
            throw new IllegalStateException(
                "Foundry is not initialized.\n" +
                "Did you access the API before the plugin enabled?"
            );
        }
        return manager;
    }

    /**
     * Initialize the API with a registry manager.
     * <p>
     * <b>Internal use only.</b> This is called by the Foundry core during startup.
     * <p>
     * <b>Thread Safety:</b> This method uses atomic compare-and-set to ensure
     * only one initialization succeeds, even if called from multiple threads.
     *
     * @param manager The registry manager
     * @throws IllegalArgumentException if manager is null
     * @throws IllegalStateException if already initialized
     */
    public static void initialize(RegistryManager manager) {
        if (manager == null) {
            throw new IllegalArgumentException("Registry manager cannot be null");
        }

        if (!registryManager.compareAndSet(null, manager)) {
            throw new IllegalStateException(
                "Foundry API already initialized.\n" +
                "Attempted to initialize with: " + manager.getClass().getName()
            );
        }
    }

    /**
     * Shutdown the API.
     * <p>
     * <b>Internal use only.</b> This is called by the Foundry core during shutdown.
     * <p>
     * <b>Thread Safety:</b> This method is thread-safe and will atomically
     * clear the registry manager reference.
     */
    public static void shutdown() {
        mechanical = at -> Optional.empty();
        lookup = at -> Optional.empty();
        chunkLookup = (world, x, z) -> List.of();
        network = null;
        registryManager.set(null);
    }

    /**
     * Check if the API is initialized.
     * <p>
     * <b>Thread Safety:</b> This method is thread-safe but the result may
     * become stale immediately after return if another thread initializes
     * or shuts down the API concurrently.
     *
     * @return true if initialized
     */
    public static boolean isInitialized() {
        return registryManager.get() != null;
    }

    /**
     * Get the API version.
     * <p>
     * This can be used to check compatibility with the current API.
     *
     * @return The API version string (e.g., "1.0.0")
     */
    public static String getApiVersion() {
        return API_VERSION;
    }
}
