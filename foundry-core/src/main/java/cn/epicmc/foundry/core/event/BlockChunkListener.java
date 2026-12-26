package cn.epicmc.foundry.core.event;

import cn.epicmc.foundry.api.block.BlockDefinition;
import cn.epicmc.foundry.api.machine.MachineDefinition;
import cn.epicmc.foundry.machine.ThermalProcessor;
import cn.epicmc.foundry.api.block.BlockState;
import cn.epicmc.foundry.api.registry.Registry;
import cn.epicmc.foundry.common.block.SimpleBlockInstance;
import cn.epicmc.foundry.core.block.BlockManager;
import cn.epicmc.foundry.storage.DatabaseManager;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.plugin.Plugin;

import cn.epicmc.foundry.storage.DatabaseManager.ChunkKey;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;

/** Restore only on the owning region. Never load terrain just to read a snapshot. */
public final class BlockChunkListener implements Listener {
    private final DatabaseManager store;
    private final BlockManager blocks;
    private final Registry<BlockDefinition> definitions;
    private final Logger logger;
    // Only retain unresolved rows of loaded chunks. No full database scan per registration.
    private record Missing(World world, Set<NamespacedKey> ids) {}
    private final Map<ChunkKey, Missing> missing = new ConcurrentHashMap<>();
    private final Set<ChunkKey> queued = ConcurrentHashMap.newKeySet();

    public BlockChunkListener(DatabaseManager store, BlockManager blocks,
                              Registry<BlockDefinition> definitions, Logger logger) {
        this.store = store;
        this.blocks = blocks;
        this.definitions = definitions;
        this.logger = logger;
    }

    public void restoreLoaded(Plugin plugin) {
        var server = plugin.getServer();
        for (var key : store.chunks()) {
            World world = server.getWorld(key.world());
            if (world == null || !world.isChunkLoaded(key.x(), key.z())) continue;
            server.getRegionScheduler().execute(plugin, world, key.x(), key.z(), () -> {
                if (world.isChunkLoaded(key.x(), key.z())) restore(world, key.x(), key.z());
            });
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onLoad(ChunkLoadEvent event) {
        restore(event.getWorld(), event.getChunk().getX(), event.getChunk().getZ());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onUnload(ChunkUnloadEvent event) {
        var key = new ChunkKey(event.getWorld().getUID(), event.getChunk().getX(), event.getChunk().getZ());
        missing.remove(key);
        blocks.unload(key.world(), key.x(), key.z());
    }

    /** Can be called by an addon thread. Only the region task touches the world or live blocks. */
    public void retryMissing(Plugin plugin) {
        missing.forEach((key, pending) -> {
            if (pending.ids().stream().noneMatch(definitions::contains) || !queued.add(key)) return;
            try {
                plugin.getServer().getRegionScheduler().execute(plugin, pending.world(), key.x(), key.z(), () -> {
                    queued.remove(key);
                    if (missing.containsKey(key) && pending.world().isChunkLoaded(key.x(), key.z()))
                        restore(pending.world(), key.x(), key.z());
                });
            } catch (RuntimeException ex) {
                queued.remove(key);
                logger.log(Level.WARNING, "Cannot schedule late block restore for " + key, ex);
            }
        });
    }

    public void restore(World world, int x, int z) {
        var chunk = new ChunkKey(world.getUID(), x, z);
        missing.remove(chunk);
        Set<NamespacedKey> unresolved = null;
        for (var row : store.rows(world.getUID(), x, z)) {
            var p = row.position();
            try {
                var key = NamespacedKey.fromString(row.definition());
                var definition = definitions.get(key).orElse(null);
                if (definition == null) {
                    if (unresolved == null) {
                        unresolved = ConcurrentHashMap.newKeySet();
                        missing.put(chunk, new Missing(world, unresolved));
                    }
                    unresolved.add(key);
                    // Publication may have raced the first lookup before the chunk was indexed.
                    definition = definitions.get(key).orElse(null);
                    if (definition == null) continue;
                    unresolved.remove(key);
                }
                Location at = new Location(world, p.x(), p.y(), p.z());
                if (blocks.hasBlock(at)) continue;
                if (world.getBlockAt(at).getType() != definition.getBaseMaterial()) {
                    store.delete(p);
                    continue;
                }
                var saved = new SimpleBlockInstance(row.id(), key, at, BlockState.valueOf(row.state()));
                cn.epicmc.foundry.api.block.BlockInstance restored;
                if (definition instanceof MachineDefinition machine) {
                    var processor = machine.createMachine(row.id(), at.clone(),
                        () -> ThermalProcessor.create(row.id(), key, at, machine));
                    if (!row.payload().isEmpty()) processor.loadSnapshot(row.payload());
                    else processor.setState(saved.getState());
                    restored = processor;
                } else {
                    if (!row.payload().isEmpty()) throw new IllegalStateException("Machine definition required");
                    var factory = definition.getFactory();
                    restored = factory == null ? saved : factory.restore(definition, saved);
                }
                if (!row.id().equals(restored.getUniqueId()) || !key.equals(restored.getDefinitionId())
                        || !p.equals(BlockManager.position(restored.getLocation()))) {
                    throw new IllegalArgumentException("Restored block identity changed");
                }
                blocks.registerBlock(restored);
            } catch (RuntimeException e) {
                logger.log(Level.WARNING, "Cannot restore block at " + p, e);
            }
        }
        if (unresolved != null && unresolved.isEmpty()) missing.remove(chunk);
    }
}
