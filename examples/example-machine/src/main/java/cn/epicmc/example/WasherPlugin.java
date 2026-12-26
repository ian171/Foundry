package cn.epicmc.example;

import cn.epicmc.foundry.api.FoundryAPI;
import cn.epicmc.foundry.api.annotations.*;
import cn.epicmc.foundry.api.block.AbstractBlock;
import cn.epicmc.foundry.api.fluid.FluidStack;
import cn.epicmc.foundry.api.item.AbstractItem;
import cn.epicmc.foundry.api.machine.MachineDefinition;
import cn.epicmc.foundry.api.machine.MachineSpec;
import cn.epicmc.foundry.api.recipe.Recipe;
import cn.epicmc.foundry.api.registry.FoundryRegistries;
import org.bukkit.NamespacedKey;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.configuration.InvalidConfigurationException;
import java.io.File;
import java.io.IOException;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.bukkit.Material.*;

public final class WasherPlugin extends JavaPlugin implements Listener {
    private static final NamespacedKey WASHER = new NamespacedKey("demo", "washer");

    @Foundry(namespace = "demo", id = "washer")
    @FoundryBlock(material = CRAFTING_TABLE, isMachine = true)
    public static final class Washer extends AbstractBlock implements MachineDefinition {
        public Washer() { super(WASHER, CRAFTING_TABLE, "洗矿机"); }
        public MachineSpec machineSpec() { return new MachineSpec(4000, 4000, 64, 5); }
    }

    @Foundry(namespace = "demo", id = "washer_item")
    @FoundryItem(material = CRAFTING_TABLE, placesBlock = "demo:washer")
    public static final class WasherItem extends AbstractItem {
        public WasherItem() { super(new NamespacedKey("demo", "washer_item"), CRAFTING_TABLE, "洗矿机"); }
    }

    private final AtomicBoolean reloading = new AtomicBoolean();

    static Recipe readRecipe(File file) throws IOException, InvalidConfigurationException {
        var config = new YamlConfiguration();
        config.load(file);
        if (!config.isInt("nuggets") || config.getInt("nuggets") < 1 || config.getInt("nuggets") > 64)
            throw new InvalidConfigurationException("nuggets must be an integer from 1 to 64");
        if (!config.isInt("energy-per-step") || config.getInt("energy-per-step") < 0
                || config.getInt("energy-per-step") > 4000)
            throw new InvalidConfigurationException("energy-per-step must be an integer from 0 to 4000");
        return new Recipe(new NamespacedKey("demo", "wash_iron"), WASHER,
            Map.of(RAW_IRON, 1), FluidStack.of(WATER, 250),
            Map.of(IRON_NUGGET, config.getInt("nuggets")), FluidStack.EMPTY, config.getInt("energy-per-step"), 10);
    }

    private void loadRecipe() throws IOException, InvalidConfigurationException {
        var wash = readRecipe(new File(getDataFolder(), "config.yml"));
        FoundryAPI.getRegistryManager().reload("demo",
            update -> update.set(FoundryRegistries.RECIPES, Map.of(wash.id(), wash)));
    }

    @Override public void onEnable() {
        saveDefaultConfig();
        try {
            loadRecipe();
        } catch (IOException | InvalidConfigurationException ex) {
            throw new IllegalStateException("Cannot load washer recipe", ex);
        }
        getServer().getPluginManager().registerEvents(this, this);
    }

    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 1 && args[0].equalsIgnoreCase("reload")) {
            if (!reloading.compareAndSet(false, true)) {
                sender.sendMessage("洗矿配方正在重载。");
                return true;
            }
            getServer().getAsyncScheduler().runNow(this, ignored -> {
                String result;
                try {
                    loadRecipe();
                    result = "洗矿配方已重载，新批次将使用新配置。";
                } catch (IOException | InvalidConfigurationException | RuntimeException ex) {
                    getLogger().warning("Keeping the previous recipe: " + ex.getMessage());
                    result = "重载失败，已保留原配方。请查看服务器日志。";
                } finally {
                    reloading.set(false);
                }
                String message = result;
                if (sender instanceof Player player)
                    player.getScheduler().run(this, task -> player.sendMessage(message), null);
                else getServer().getGlobalRegionScheduler().execute(this, () -> sender.sendMessage(message));
            });
            return true;
        }
        if (args.length != 0) return false;
        if (sender instanceof Player player) {
            if (!player.getInventory().addItem(new WasherItem().createItemStack()).isEmpty())
                player.sendMessage("背包已满，请先腾出一个空位。");
        }
        return true;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void interact(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getClickedBlock() == null) return;
        var machine = FoundryAPI.getMachine(event.getClickedBlock().getLocation()).orElse(null);
        if (machine == null || !machine.getDefinitionId().equals(WASHER)) return;
        event.setCancelled(true);
        if (event.getHand() != EquipmentSlot.HAND) return;

        var player = event.getPlayer();
        var inventory = player.getInventory();
        ItemStack held = inventory.getItemInMainHand();
        if (held.getType().isAir()) {
            int amount = machine.extract(IRON_NUGGET, 64, false);
            if (amount > 0) inventory.setItemInMainHand(new ItemStack(IRON_NUGGET, amount));
        } else if (!held.hasItemMeta()) {
            switch (held.getType()) {
                case COAL -> {
                    if (machine.energy().insert(400, true) == 400) {
                        machine.energy().insert(400, false);
                        held.setAmount(held.getAmount() - 1);
                        inventory.setItemInMainHand(held);
                    }
                }
                case WATER_BUCKET -> {
                    var water = FluidStack.of(WATER, 1000);
                    if (held.getAmount() == 1 && machine.fluids().fill(water, true) == 1000) {
                        machine.fluids().fill(water, false);
                        inventory.setItemInMainHand(new ItemStack(BUCKET));
                    }
                }
                case RAW_IRON -> {
                    if (machine.insert(RAW_IRON, 1, false) == 1) {
                        held.setAmount(held.getAmount() - 1);
                        inventory.setItemInMainHand(held);
                    }
                }
                default -> player.sendMessage("手持煤炭、水桶或粗铁右键投入，空手右键收取铁粒。");
            }
        }
        player.sendMessage("洗矿机 | " + machine.energy().getStored() + " EU | "
            + machine.fluids().getFluidInTank(0).getAmount() + " mB | 粗铁 "
            + machine.inputs().getOrDefault(RAW_IRON, 0) + " | 进度 " + machine.progress() + "/10");
    }
}
