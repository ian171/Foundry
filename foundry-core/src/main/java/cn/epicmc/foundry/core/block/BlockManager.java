package cn.epicmc.foundry.core.block;

import cn.epicmc.foundry.api.block.BlockDefinition;
import cn.epicmc.foundry.api.block.BlockInstance;
import cn.epicmc.foundry.api.block.BlockIdentity;
import cn.epicmc.foundry.api.machine.MachineDefinition;
import cn.epicmc.foundry.api.network.FluidNetwork;
import cn.epicmc.foundry.api.network.PipeDefinition;
import cn.epicmc.foundry.machine.ProcessingMachine;
import cn.epicmc.foundry.network.PipeRoutes;
import cn.epicmc.foundry.storage.DatabaseManager;
import cn.epicmc.foundry.storage.DatabaseManager.ChunkKey;
import cn.epicmc.foundry.storage.DatabaseManager.Position;
import cn.epicmc.foundry.storage.DatabaseManager.Row;
import org.bukkit.Location;
import org.bukkit.plugin.Plugin;
import cn.epicmc.foundry.api.recipe.Recipe;
import cn.epicmc.foundry.api.registry.Registry;
import cn.epicmc.foundry.api.machine.MachineRuntime;
import cn.epicmc.foundry.api.block.BlockDefinition;
import cn.epicmc.foundry.api.mechanical.MechanicalDefinition;
import cn.epicmc.foundry.api.mechanical.MechanicalPort;

import java.util.*;

/** Live instances only. Chunk eviction saves state, physical destruction deletes it. */
public class BlockManager {
    private final Map<ChunkKey, Map<Position, BlockInstance>> chunks = new HashMap<>();
    private final Map<UUID, BlockInstance> instances = new HashMap<>();
    private final DatabaseManager store;
    private final MachineScheduler scheduler;

    private final MechanicalGrid grid = new MechanicalGrid();
    private Registry<BlockDefinition> definitions;

    public synchronized void enableMechanics(Registry<BlockDefinition> definitions) {
        if (this.definitions != null || !instances.isEmpty()) throw new IllegalStateException("Already started");
        this.definitions = Objects.requireNonNull(definitions);
    }

    public void advanceMechanics() { grid.advance(); }

    public Optional<MechanicalPort> mechanicalPort(Location at) {
        return Optional.ofNullable(grid.get(position(at)));
    }

    public BlockManager() {
        this(null);
    }

    public BlockManager(DatabaseManager store) {
        this(store, null, null);
    }

    public BlockManager(DatabaseManager store, Plugin plugin, Registry<Recipe> recipes) {
        this(store, plugin, recipes, null);
    }

    public BlockManager(DatabaseManager store, Plugin plugin, Registry<Recipe> recipes,
                        Registry<BlockDefinition> definitions) {
        this.store = store;
        scheduler = plugin == null ? null : new MachineScheduler(plugin, recipes, definitions, this::checkpoint);
    }

    private FluidTransfers transfers;
    private Registry<cn.epicmc.foundry.api.block.BlockDefinition> networkDefinitions;

    public FluidNetwork enableTransfers(Plugin plugin, Registry<cn.epicmc.foundry.api.block.BlockDefinition> definitions) {
        if (transfers != null || !instances.isEmpty()) throw new IllegalStateException("Already started");
        networkDefinitions = definitions;
        var server = plugin.getServer();
        transfers = new FluidTransfers(store, (pos, task) -> {
            var world = Objects.requireNonNull(server.getWorld(pos.world()), "World unloaded");
            server.getRegionScheduler().execute(plugin, world, pos.x() >> 4, pos.z() >> 4, task);
        }, this::getBlock);
        return transfers;
    }

    private PipeRoutes.Node prepare(Position p, BlockInstance instance) {
        if (transfers == null) return null;
        var def = networkDefinitions.get(instance.getDefinitionId()).orElse(null);
        var at = new PipeRoutes.Pos(p.world(), p.x(), p.y(), p.z());
        if (def instanceof PipeDefinition pipe) {
            var part = Objects.requireNonNull(pipe.pipe(instance));
            return new PipeRoutes.Node(instance.getUniqueId(), at, part.powered(false), null);
        }
        if (!(instance instanceof MachineRuntime)) return null;
        var layout = def instanceof MachineDefinition machine ? machine.ports() : null;
        if (instance instanceof ProcessingMachine processor) processor.configurePorts(layout);
        return new PipeRoutes.Node(instance.getUniqueId(), at, null, layout == null ? null : layout.fluid());
    }

    private void checkpoint(MachineRuntime machine) {
        if (transfers != null && getBlock(machine.getUniqueId()).orElse(null) == machine)
            transfers.recover(machine);
        synchronized (this) {
            if (instances.get(machine.getUniqueId()) == machine) save(position(machine.getLocation()), machine);
        }
    }

    private void detach(Position p, BlockInstance instance) {
        grid.remove(p);
        if (scheduler != null && instance instanceof MachineRuntime machine) {
            scheduler.remove(p.chunk(), machine);
        }
        if (transfers != null) transfers.routes.remove(instance.getUniqueId());
        instances.remove(instance.getUniqueId());
    }

    public static Position position(Location at) {
        return new Position(at.getWorld().getUID(), at.getBlockX(), at.getBlockY(), at.getBlockZ());
    }

    public synchronized void registerBlock(BlockInstance instance) {
        Position p = position(instance.getLocation());
        UUID id = Objects.requireNonNull(instance.getUniqueId());
        BlockInstance existing = instances.get(id);
        if (existing != null && existing != instance) {
            throw new IllegalArgumentException("Duplicate block UUID " + id);
        }
        var definition = definitions == null ? null : definitions.get(instance.getDefinitionId()).orElse(null);
        var part = definition instanceof MechanicalDefinition mechanical
            ? Objects.requireNonNull(mechanical.mechanicalPart(instance)) : null;
        if (instance instanceof MachineRuntime runtime && runtime.interval() < 1)
            throw new IllegalArgumentException("Invalid machine interval");
        var node = prepare(p, instance);
        save(p, instance);
        BlockInstance previous = chunks.computeIfAbsent(p.chunk(), k -> new HashMap<>()).put(p, instance);
        if (previous != null) detach(p, previous);
        var drive = part == null ? null : grid.attach(p, part);
        if (scheduler != null && instance instanceof MachineRuntime machine) {
            scheduler.add(p.chunk(), machine, drive);
        }
        instances.put(id, instance);
        if (node != null) transfers.routes.add(node);
    }

    private void save(Position p, BlockInstance instance) {
        if (store != null) {
            store.put(new Row(p, instance.getUniqueId(), instance.getDefinitionId().toString(),
                instance.getState().name(), instance instanceof MachineRuntime machine ? machine.snapshot() : ""));
        }
    }

    public synchronized void unregisterBlock(BlockInstance instance) {
        Position p = position(instance.getLocation());
        Map<Position, BlockInstance> chunk = chunks.get(p.chunk());
        if (chunk == null || chunk.get(p) != instance) return;
        chunk.remove(p);
        if (chunk.isEmpty()) chunks.remove(p.chunk());
        detach(p, instance);
        if (store != null) store.delete(p);
    }

    /** A confirmed world change also invalidates snapshots awaiting region restoration. */
    public synchronized void removeAt(Location location) {
        Position p = position(location);
        BlockInstance instance = chunks.getOrDefault(p.chunk(), Map.of()).get(p);
        if (instance != null) unregisterBlock(instance);
        else if (store != null) store.delete(p);
    }

    public synchronized Optional<BlockInstance> getBlock(Location location) {
        Position p = position(location);
        return Optional.ofNullable(chunks.getOrDefault(p.chunk(), Map.of()).get(p));
    }

    public synchronized Optional<BlockInstance> getBlock(UUID uuid) {
        return Optional.ofNullable(instances.get(uuid));
    }

    public List<BlockIdentity> getLoadedBlocks(UUID world, int chunkX, int chunkZ) {
        Map<Position, BlockInstance> snapshot;
        synchronized (this) {
            snapshot = Map.copyOf(chunks.getOrDefault(new ChunkKey(world, chunkX, chunkZ), Map.of()));
        }
        // Do not invoke addon getters under the manager lock.
        var result = new ArrayList<BlockIdentity>(snapshot.size());
        snapshot.forEach((p, block) -> result.add(new BlockIdentity(world, p.x(), p.y(), p.z(),
            block.getUniqueId(), block.getDefinitionId())));
        return List.copyOf(result);
    }

    public synchronized Collection<BlockInstance> getAllBlocks() {
        return List.copyOf(instances.values());
    }

    public boolean hasBlock(Location location) {
        return getBlock(location).isPresent();
    }

    public synchronized void unload(UUID world, int x, int z) {
        Map<Position, BlockInstance> chunk = chunks.remove(new ChunkKey(world, x, z));
        if (chunk == null) return;
        chunk.forEach((p, instance) -> {
            save(p, instance);
            detach(p, instance);
        });
    }

    /** Only inspect blocks owned by the calling region. */
    public int cleanupInvalidBlocks() {
        int removed = 0;
        for (BlockInstance instance : getAllBlocks()) {
            Location at = instance.getLocation();
            if (org.bukkit.Bukkit.isOwnedByCurrentRegion(at) && instance.isLoaded() && !instance.isValid()) {
                unregisterBlock(instance);
                removed++;
            }
        }
        return removed;
    }

    public synchronized int getBlockCount() {
        return instances.size();
    }

    public void clear() {
        if (transfers != null) transfers.close();
        clearBlocks();
    }

    private synchronized void clearBlocks() {
        for (var key : List.copyOf(chunks.keySet())) unload(key.world(), key.x(), key.z());
        chunks.clear();
        instances.clear();
    }
}
