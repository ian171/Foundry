package cn.epicmc;

import cn.epicmc.foundry.api.FoundryAPI;
import cn.epicmc.gui.GuiManager;
import cn.epicmc.foundry.api.registry.FoundryRegistries;
import cn.epicmc.foundry.api.registry.RegistrationPhase;
import cn.epicmc.foundry.common.unit.DependencyFinder;
import cn.epicmc.foundry.common.unit.StandardUnitsRegistration;
import cn.epicmc.foundry.core.annotation.AnnotationProcessor;
import cn.epicmc.foundry.core.annotation.AnnotationScanner;
import cn.epicmc.foundry.core.block.BlockManager;
import cn.epicmc.foundry.core.event.BlockEventDispatcher;
import cn.epicmc.foundry.core.event.FoundryBlockListener;
import cn.epicmc.foundry.core.registry.SimpleRegistryManager;
import cn.epicmc.foundry.core.event.BlockChunkListener;
import cn.epicmc.foundry.storage.DatabaseManager;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.sql.SQLException;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Main class for the Foundry framework.
 * <p>
 * This plugin provides the core infrastructure for technology mods
 * on Bukkit/Paper servers.
 */
public class Foundry extends JavaPlugin {

    public static Logger logger;

    private SimpleRegistryManager registryManager;
    private BlockManager blockManager;
    private DatabaseManager store;
    private BlockEventDispatcher eventDispatcher;
    private FoundryBlockListener blockListener;
    /**
     * Version Rules:
     * <p>
     * The first number is the Major Version, changed when the significant codes are submitted.
     * <p>
     * The second number is the Minor Version, changed when minecraft updated. Current version: 26.x
     * <p>
     * The third version is Patch Version, changed when APIs or functions updated or deleted.
     * <p>
     * The fourth version is Subtle Version, changed when you discovered that you had wrote stupid codes and don't want others to know.
     */
    public static int[] version = new int[]{0,0,1,4};

    public static void printVersion(Logger logger){
        StringBuilder tversion = new StringBuilder();
        for (int i = 0;i<= version.length-1;i++){
            tversion.append(Integer.parseInt(String.valueOf(version[i])));
            tversion.append(".");
        }
        //remove the . in the end.
        tversion.deleteCharAt(7);
        logger.info("Current version: "+ tversion);
        //System.out.println("Current version: "+ tversion);
    }
    @Override
    public void onLoad() {
        getLogger().info("Loading Foundry framework...");
        logger = getLogger();

        // Initialize registry system
        registryManager = new SimpleRegistryManager(this);

        // Create core registries during BOOTSTRAP phase
        createCoreRegistries(registryManager);

        // Initialize API
        FoundryAPI.initialize(registryManager);

        getLogger().info("Foundry framework loaded");
    }

    /**
     * Create all core Foundry registries.
     * <p>
     * This must be called during the BOOTSTRAP phase (onLoad).
     */
    static void createCoreRegistries(SimpleRegistryManager manager) {

        // Create unit registries (static - cannot be modified after WORLD_LOAD)
        manager.createRegistry(FoundryRegistries.ENERGY_UNITS, false);
        manager.createRegistry(FoundryRegistries.FLUID_UNITS, false);
        manager.createRegistry(FoundryRegistries.TEMPERATURE_UNITS, false);
        manager.createRegistry(FoundryRegistries.PRESSURE_UNITS, false);

        // Addons can register heat units and fuels when they enable.
        manager.createRegistry(FoundryRegistries.HEAT_UNITS, true);
        manager.createRegistry(FoundryRegistries.FUELS, true);

        // Create block and item registries (dynamic - can be modified at runtime)
        manager.createRegistry(FoundryRegistries.BLOCKS, true);
        manager.createRegistry(FoundryRegistries.ITEMS, true);
        manager.createRegistry(FoundryRegistries.RECIPES, true);
        manager.createRegistry(FoundryRegistries.FLUIDS, true);
    }

    @Override
    public void onEnable() {
        printBanner();
        // Initialize managers
        try {
            store = new DatabaseManager(getDataFolder().toPath().resolve("blocks.db"), getLogger());
        } catch (IOException | SQLException e) {
            throw new IllegalStateException("Cannot open Foundry block database", e);
        }
        blockManager = new BlockManager(store, this, registryManager.getRegistry(FoundryRegistries.RECIPES),
            registryManager.getRegistry(FoundryRegistries.BLOCKS));
        FoundryAPI.bindBlockLookup(blockManager::getBlock);
        FoundryAPI.bindChunkBlockLookup(blockManager::getLoadedBlocks);
        FoundryAPI.bindFluidNetwork(blockManager.enableTransfers(this,
            registryManager.getRegistry(FoundryRegistries.BLOCKS)));

        blockManager.enableMechanics(registryManager.getRegistry(FoundryRegistries.BLOCKS));
        FoundryAPI.bindMechanicalLookup(blockManager::mechanicalPort);
        getServer().getGlobalRegionScheduler().runAtFixedRate(this, task -> blockManager.advanceMechanics(), 1, 1);

        GuiManager.initialize(this);

        // Initialize event system
        eventDispatcher = new BlockEventDispatcher(blockManager, getLogger());
        blockListener = new FoundryBlockListener(
            blockManager,
            registryManager,
            eventDispatcher,
            getLogger()
        );

        // Register event listener
        getServer().getPluginManager().registerEvents(blockListener, this);

        registerContent(registryManager, this, DependencyFinder.getDependentPlugins(getName(), true),
            new AnnotationScanner(getLogger()));

        var chunks = new BlockChunkListener(store, blockManager,
            registryManager.getRegistry(FoundryRegistries.BLOCKS), getLogger());
        getServer().getPluginManager().registerEvents(chunks, this);
        registryManager.onBlocksChanged(() -> chunks.retryMissing(this));
        chunks.restoreLoaded(this);

        getLogger().info("Foundry framework enabled");
        getLogger().info("Registered " + blockManager.getBlockCount() + " blocks");
    }

    @Override
    public void onDisable() {
        getLogger().info("Disabling Foundry framework...");

        if (registryManager != null && registryManager.getCurrentPhase() == RegistrationPhase.RUNTIME) {
            registryManager.transitionTo(RegistrationPhase.SHUTDOWN);
        }

        if (GuiManager.getInstance() != null) GuiManager.getInstance().cleanup();

        try (var database = store) {
            if (blockManager != null) blockManager.clear();
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Cannot flush block database", e);
        } finally {
            FoundryAPI.shutdown();
        }

        getLogger().info("Foundry framework disabled");
    }

    static void registerContent(SimpleRegistryManager manager, Plugin host,
                                List<Plugin> dependents, AnnotationScanner scanner) {
        manager.transitionTo(RegistrationPhase.REGISTRY);
        StandardUnitsRegistration.registerAll(manager);

        AnnotationProcessor processor = new AnnotationProcessor(manager, host.getLogger());
        processor.processClasses(scanner.scanPlugin(host));
        for (Plugin dependent : dependents) {
            processor.processClasses(scanner.scanPlugin(dependent));
        }

        manager.transitionTo(RegistrationPhase.WORLD_LOAD);
        manager.transitionTo(RegistrationPhase.RUNTIME);
    }

    /**
     * Get the block manager.
     *
     * @return The block manager
     */
    public BlockManager getBlockManager() {
        return blockManager;
    }

    /**
     * Get the event dispatcher.
     *
     * @return The event dispatcher
     */
    public BlockEventDispatcher getEventDispatcher() {
        return eventDispatcher;
    }


    private void printBanner(){
        this.getLogger().info("""
                
                ███████╗ ██████╗ ██╗   ██╗███╗   ██╗██████╗ ██████╗ ██╗   ██╗
                ██╔════╝██╔═══██╗██║   ██║████╗  ██║██╔══██╗██╔══██╗╚██╗ ██╔╝
                █████╗  ██║   ██║██║   ██║██╔██╗ ██║██║  ██║██████╔╝ ╚████╔╝\s
                ██╔══╝  ██║   ██║██║   ██║██║╚██╗██║██║  ██║██╔══██╗  ╚██╔╝ \s
                ██║     ╚██████╔╝╚██████╔╝██║ ╚████║██████╔╝██║  ██║   ██║  \s
                ╚═╝      ╚═════╝  ╚═════╝ ╚═╝  ╚═══╝╚═════╝ ╚═╝  ╚═╝   ╚═╝  \s
                
                """);
        printVersion(this.getLogger());

    }
}
