package cn.epicmc.foundry.core.event;

import cn.epicmc.foundry.api.annotations.FoundryItem;
import cn.epicmc.foundry.api.block.BlockDefinition;
import cn.epicmc.foundry.api.machine.MachineDefinition;
import cn.epicmc.foundry.machine.ThermalProcessor;
import cn.epicmc.foundry.api.block.BlockInstance;
import cn.epicmc.foundry.api.block.PlacementContext;
import cn.epicmc.foundry.api.item.AbstractItem;
import cn.epicmc.foundry.api.item.ItemDefinition;
import cn.epicmc.foundry.api.registry.FoundryRegistries;
import cn.epicmc.foundry.api.registry.Registry;
import cn.epicmc.foundry.api.registry.RegistryManager;
import cn.epicmc.foundry.common.block.SimpleBlockInstance;
import cn.epicmc.foundry.core.block.BlockManager;

import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.block.Action;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import cn.epicmc.foundry.api.mechanical.MechanicalPort;

import java.util.Iterator;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

/**
 * Bukkit event listener for Foundry blocks.
 * <p>
 * This listener intercepts Bukkit block events and dispatches them to
 * the appropriate Foundry block definitions via {@link BlockEventDispatcher}.
 */
public class FoundryBlockListener implements Listener {

    private final BlockManager blockManager;
    private final RegistryManager registryManager;
    private final BlockEventDispatcher eventDispatcher;
    private final Logger logger;

    public FoundryBlockListener(
        BlockManager blockManager,
        RegistryManager registryManager,
        BlockEventDispatcher eventDispatcher,
        Logger logger
    ) {
        this.blockManager = blockManager;
        this.registryManager = registryManager;
        this.eventDispatcher = eventDispatcher;
        this.logger = logger;
    }

    /** Sample the final block-use decision after protection and addon listeners. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCrank(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getHand() != EquipmentSlot.HAND
                || event.useInteractedBlock() == org.bukkit.event.Event.Result.DENY) return;
        var block = event.getClickedBlock();
        if (block != null) blockManager.mechanicalPort(block.getLocation()).ifPresent(MechanicalPort::turn);
    }

    private record Placement(BlockDefinition definition, BlockInstance instance) {}
    private final Map<BlockPlaceEvent, Placement> pending = new ConcurrentHashMap<>();

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockPlace(BlockPlaceEvent event) {
        if (!event.canBuild()) return;
        NamespacedKey id = AbstractItem.getFoundryId(event.getItemInHand());
        if (id == null) return;

        try {
            ItemDefinition item = registryManager.getRegistry(FoundryRegistries.ITEMS).get(id)
                .orElseThrow(() -> new IllegalArgumentException("Unknown item " + id));
            NamespacedKey target = item.getBlockDefinition();
            if (target == null) {
                FoundryItem annotation = item.getClass().getAnnotation(FoundryItem.class);
                if (annotation != null && !annotation.placesBlock().isBlank()) {
                    target = NamespacedKey.fromString(annotation.placesBlock());
                }
            }
            if (target == null) {
                event.setCancelled(true);
                return;
            }
            BlockDefinition definition = registryManager.getRegistry(FoundryRegistries.BLOCKS)
                .get(target).orElseThrow();
            Location at = event.getBlockPlaced().getLocation();
            if (item.getBaseMaterial() != event.getItemInHand().getType()
                    || definition.getBaseMaterial() != event.getBlockPlaced().getType()) {
                throw new IllegalArgumentException("Unexpected material");
            }
            BlockInstance instance;
            if (definition instanceof MachineDefinition machine) {
                var uuid = java.util.UUID.randomUUID();
                var key = target;
                var runtime = machine.createMachine(uuid, at.clone(),
                    () -> ThermalProcessor.create(uuid, key, at, machine));
                if (!uuid.equals(runtime.getUniqueId()) || runtime.interval() < 1)
                    throw new IllegalArgumentException("Invalid machine identity or interval");
                instance = runtime;
            } else {
                var factory = definition.getFactory();
                instance = factory == null ? new SimpleBlockInstance(target, at)
                    : factory.create(definition, at.clone(), createPlacementContext(event));
            }
            if (instance.getUniqueId() == null || !target.equals(instance.getDefinitionId())
                    || instance.getState() == null
                    || !BlockManager.position(at).equals(BlockManager.position(instance.getLocation()))
                    || blockManager.getBlock(instance.getUniqueId()).isPresent()) {
                throw new IllegalArgumentException("Invalid factory result");
            }
            pending.put(event, new Placement(definition, instance));
        } catch (RuntimeException e) {
            event.setCancelled(true);
            logger.log(java.util.logging.Level.WARNING, "Cannot place " + id, e);
        }
    }

    // Always remove the prepared instance, including when a later handler cancels.
    @EventHandler(priority = EventPriority.MONITOR)
    public void finishPlacement(BlockPlaceEvent event) {
        Placement placement = pending.remove(event);
        if (event.isCancelled() || !event.canBuild()) return;
        if (placement == null) {
            forget(event.getBlockPlaced());
            return;
        }
        blockManager.registerBlock(placement.instance());
        eventDispatcher.dispatchPlace(placement.definition(), createPlacementContext(event));
    }

    private void forget(Block block) {
        blockManager.removeAt(block.getLocation());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void finishBreak(BlockBreakEvent event) {
        forget(event.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void finishExplosion(BlockExplodeEvent event) {
        event.blockList().forEach(this::forget);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void finishExplosion(EntityExplodeEvent event) {
        event.blockList().forEach(this::forget);
    }

    /**
     * Handle block break events.
     */
    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        Location location = event.getBlock().getLocation();
        Optional<BlockInstance> instanceOpt = blockManager.getBlock(location);

        if (instanceOpt.isPresent()) {
            BlockInstance instance = instanceOpt.get();

            // Get block definition from registry
            Registry<BlockDefinition> registry =
                registryManager.getRegistry(FoundryRegistries.BLOCKS);

            Optional<BlockDefinition> definitionOpt = registry.get(instance.getDefinitionId());

            if (definitionOpt.isPresent()) {
                BlockDefinition definition = definitionOpt.get();

                // Dispatch event
                boolean cancel = eventDispatcher.dispatchBreak(definition, event.getPlayer());

                if (cancel) {
                    event.setCancelled(true);
                    logger.fine("Cancelled break of Foundry block: " + instance.getDefinitionId());
                }
            }
        }
    }

    /**
     * Handle player interaction events.
     */
    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onPlayerInteract(PlayerInteractEvent event) {
        Block block = event.getClickedBlock();
        if (block == null) {
            return;
        }

        Optional<BlockInstance> instanceOpt = blockManager.getBlock(block.getLocation());

        if (instanceOpt.isPresent()) {
            BlockInstance instance = instanceOpt.get();

            // Get block definition from registry
            Registry<BlockDefinition> registry =
                registryManager.getRegistry(FoundryRegistries.BLOCKS);

            Optional<BlockDefinition> definitionOpt = registry.get(instance.getDefinitionId());

            if (definitionOpt.isPresent()) {
                BlockDefinition definition = definitionOpt.get();

                // Dispatch event
                boolean cancel = eventDispatcher.dispatchInteract(
                    definition,
                    event.getPlayer(),
                    event.getAction()
                );

                if (cancel) {
                    event.setCancelled(true);
                    logger.fine("Handled interaction with Foundry block: " +
                              instance.getDefinitionId());
                }
            }
        }
    }

    /**
     * Handle block explosion events.
     */
    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        handleExplosion(event.blockList().iterator(), event.getYield());
    }

    /**
     * Handle entity explosion events.
     */
    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        handleExplosion(event.blockList().iterator(), event.getYield());
    }

    /**
     * Handle explosion damage to Foundry blocks.
     */
    private void handleExplosion(Iterator<Block> blocks, float yield) {
        Registry<BlockDefinition> registry =
            registryManager.getRegistry(FoundryRegistries.BLOCKS);

        while (blocks.hasNext()) {
            Block block = blocks.next();
            Optional<BlockInstance> instanceOpt = blockManager.getBlock(block.getLocation());

            if (instanceOpt.isPresent()) {
                BlockInstance instance = instanceOpt.get();
                Optional<BlockDefinition> definitionOpt = registry.get(instance.getDefinitionId());

                if (definitionOpt.isPresent()) {
                    BlockDefinition definition = definitionOpt.get();

                    // Dispatch event
                    boolean allowDestruction = eventDispatcher.dispatchExplode(definition, yield);

                    if (!allowDestruction) {
                        // Remove from explosion block list
                        blocks.remove();
                        logger.fine("Protected Foundry block from explosion: " +
                                  instance.getDefinitionId());
                    }
                }
            }
        }
    }

    /**
     * Create a placement context from a block place event.
     */
    private PlacementContext createPlacementContext(BlockPlaceEvent event) {
        return new PlacementContext() {
            @Override
            public Optional<Player> getPlayer() {
                return Optional.of(event.getPlayer());
            }

            /**
             * Get the face of the block that was clicked during placement.
             * <p>
             * This can be used to determine the orientation of the placed block.
             *
             * @return The clicked block face
             */
            @Override
            public BlockFace getClickedFace() {
                return event.getBlockAgainst().getFace(event.getBlockPlaced());
            }

            /**
             * Get the face of the new block relative to the clicked block.
             * <p>
             * This is typically the opposite of the clicked face and represents
             * the direction the block is facing.
             *
             * @return The placement face
             */
            @Override
            public BlockFace getPlacementFace() {
                return event.getBlockPlaced().getFace(event.getBlockAgainst());
            }

            /**
             * Get the item stack used to place this block.
             * <p>
             * This can contain custom NBT data or other information that should
             * be transferred to the placed block.
             *
             * @return The item stack, or empty if not placed from an item
             */
            @Override
            public Optional<ItemStack> getItemStack() {
                return Optional.ofNullable(event.getItemInHand());
            }

            @Override
            public boolean isReplacing() {
                return !event.getBlockReplacedState().getType().isAir();
            }
        };
    }
}
