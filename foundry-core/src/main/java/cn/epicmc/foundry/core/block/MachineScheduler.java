package cn.epicmc.foundry.core.block;

import cn.epicmc.foundry.api.block.BlockDefinition;
import cn.epicmc.foundry.api.block.BlockState;
import cn.epicmc.foundry.api.recipe.Recipe;
import cn.epicmc.foundry.api.registry.Registry;
import cn.epicmc.foundry.api.machine.MachineRuntime;
import cn.epicmc.foundry.storage.DatabaseManager.ChunkKey;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.plugin.Plugin;
import org.bukkit.NamespacedKey;

import cn.epicmc.foundry.api.mechanical.MechanicalPart;
import cn.epicmc.foundry.api.mechanical.MechanicalPort;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.logging.Level;

/** One regional task per loaded chunk and interval. Membership changes under the block manager lock. */
final class MachineScheduler {
    private record Group(ChunkKey chunk, int interval) {}
    private static final class Batch {
        final Map<MachineRuntime, Optional<MechanicalPort>> machines = new ConcurrentHashMap<>();
        ScheduledTask task;
    }

    private final Map<Group, Batch> batches = new HashMap<>();
    private final Plugin plugin;
    private final Registry<Recipe> recipes;
    private final Registry<BlockDefinition> definitions;
    private final Consumer<MachineRuntime> checkpoint;
    private record Index(long revision, Map<NamespacedKey, List<Recipe>> byMachine) {}
    private volatile Index index = new Index(-1, Map.of());

    // A same-ID replacement or remove/add pair can leave the recipe count unchanged.
    private Index index() {
        Index current = index;
        if (current.revision() == recipes.revision()) return current;
        synchronized (this) {
            long revision = recipes.revision();
            if (index.revision() != revision) {
                Map<NamespacedKey, List<Recipe>> grouped = new HashMap<>();
                for (Recipe recipe : recipes.values()) {
                    grouped.computeIfAbsent(recipe.machine(), ignored -> new ArrayList<>()).add(recipe);
                }
                grouped.replaceAll((key, list) -> List.copyOf(list));
                index = new Index(revision, Map.copyOf(grouped));
            }
            return index;
        }
    }

    MachineScheduler(Plugin plugin, Registry<Recipe> recipes, Registry<BlockDefinition> definitions,
                     Consumer<MachineRuntime> checkpoint) {
        this.plugin = plugin;
        this.recipes = recipes;
        this.definitions = definitions;
        this.checkpoint = checkpoint;
    }

    void add(ChunkKey chunk, MachineRuntime machine, MechanicalPort drive) {
        var group = new Group(chunk, machine.interval());
        var batch = batches.computeIfAbsent(group, key -> {
            var created = new Batch();
            created.task = plugin.getServer().getRegionScheduler().runAtFixedRate(plugin,
                machine.getLocation(), ignored -> run(created), key.interval(), key.interval());
            return created;
        });
        batch.machines.put(machine, Optional.ofNullable(drive).filter(p -> p.part().kind() == MechanicalPart.Kind.LOAD));
    }

    void remove(ChunkKey chunk, MachineRuntime machine) {
        var key = new Group(chunk, machine.interval());
        var batch = batches.get(key);
        if (batch == null) return;
        batch.machines.remove(machine);
        if (batch.machines.isEmpty()) {
            batches.remove(key);
            batch.task.cancel();
        }
    }

    private void run(Batch batch) {
        var byMachine = index().byMachine();
        for (var entry : batch.machines.entrySet()) {
            var machine = entry.getKey();
            try {
                // Keep removed definitions dormant, preserving their payload and disabled state.
                if (definitions != null && !definitions.contains(machine.getDefinitionId())) continue;
                var drive = entry.getValue();
                if (drive.isPresent() && !drive.get().powered()) {
                    var state = machine.getState();
                    if (state == BlockState.ACTIVE || state == BlockState.IDLE) {
                        machine.setState(BlockState.PAUSED);
                        checkpoint.accept(machine);
                    }
                    continue;
                }
                machine.tick(byMachine.getOrDefault(machine.getDefinitionId(), List.of()));
                checkpoint.accept(machine);
            } catch (RuntimeException e) {
                machine.setState(BlockState.ERROR);
                plugin.getLogger().log(Level.SEVERE, "Machine tick failed " + machine.getUniqueId(), e);
            }
        }
    }
}
