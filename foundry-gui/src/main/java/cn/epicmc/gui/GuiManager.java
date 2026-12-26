package cn.epicmc.gui;

import lombok.Getter;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * GUI 管理器（单例）
 * 管理所有 GUI 会话和表单
 */
public class GuiManager {

    @Getter
    private static volatile GuiManager instance;

    /**
     * -- GETTER --
     *  获取插件实例
     *
     * @return 插件实例
     */
    @Getter
    private final JavaPlugin plugin;

    /**
     * 活跃会话映射（玩家 UUID -> 会话）
     */
    private final Map<UUID, GuiSession> activeSessions = new ConcurrentHashMap<>();

    /**
     * Inventory 到会话的映射（用于快速查找）
     */
    // Retirement must never call Inventory.hashCode/equals on another region.
    private final Map<Inventory, GuiSession> inventorySessionMap = Collections.synchronizedMap(new IdentityHashMap<>());

    /**
     * 注册的表单映射（表单 ID -> 表单类）
     */
    private final Map<String, Class<? extends GuiForm>> registeredForms = new ConcurrentHashMap<>();

    /**
     * 私有构造函数
     * @param plugin 插件实例
     */
    private GuiManager(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    /**
     * 初始化管理器，并启动超时清理任务（每 30 秒检查一次，超时 5 分钟）
     * @param plugin 插件实例
     */
    public static void initialize(JavaPlugin plugin) {
        if (instance == null) {
            instance = new GuiManager(plugin);
            // 每 30 秒清理一次超时会话（兼容 Folia）
            Bukkit.getPluginManager().registerEvents(new GuiListener(), plugin);
            GuiManager manager = instance;
            Bukkit.getGlobalRegionScheduler().runAtFixedRate(plugin,
                    task -> manager.cleanupTimedOutSessions(), 600L, 600L);
        }
    }

    /**
     * 打开表单
     * @param player 玩家
     * @param form 表单
     * @return 创建的会话
     */
    public GuiSession openForm(Player player, GuiForm form) {
        requireOwner(player);
        if (this != instance || !player.isOnline()) throw new IllegalStateException("GUI unavailable");
        form.bind(player);
        // 关闭玩家已有的会话
        closeSession(player);

        // 初始化表单元素
        form.initialize();

        // 创建新会话
        GuiSession session = new GuiSession(player, form);
        GuiSession replaced = activeSessions.put(player.getUniqueId(), session);
        if (replaced != null) retire(replaced);

        // 渲染表单
        try {
            form.render(player, session);
        } catch (RuntimeException | Error ex) {
            discard(session);
            throw ex;
        }

        return session;
    }

    /**
     * 关闭玩家的会话
     * @param player 玩家
     */
    public void closeSession(Player player) {
        GuiSession session = getSession(player);
        if (session != null && session.player() == player) session.close();
    }

    static void bind(AtomicReference<UUID> owner, UUID id) {
        UUID previous = owner.compareAndExchange(null, id);
        if (previous != null && !previous.equals(id)) throw new IllegalStateException("Use a form per player");
    }

    static void requireOwner(Player player) {
        if (!Bukkit.isOwnedByCurrentRegion(player)) {
            throw new IllegalStateException("Use the player's entity scheduler");
        }
    }

    boolean current(GuiSession session) {
        return instance == this && session.isActive() && activeSessions.get(session.getPlayerUuid()) == session;
    }

    void later(GuiSession session, Consumer<Player> action) {
        if (!current(session)) return;
        Player player = session.player();
        if (!player.getScheduler().execute(plugin, () -> {
            if (!current(session)) return;
            if (!player.isOnline()) discard(session);
            else action.accept(player);
        }, () -> discard(session), 1L)) discard(session);
    }

    void close(GuiSession session) {
        if (!current(session)) return;
        Player player = session.player();
        if (!Bukkit.isOwnedByCurrentRegion(player)) {
            later(session, ignored -> close(session));
            return;
        }
        if (discard(session) && session.isViewing()) player.closeInventory();
    }

    /**
     * 获取玩家的活跃会话
     * @param player 玩家
     * @return 会话（可能为 null）
     */
    public GuiSession getSession(Player player) {
        return activeSessions.get(player.getUniqueId());
    }

    /**
     * 通过 Inventory 获取会话
     * @param inventory Inventory
     * @return 会话（可能为 null）
     */
    public GuiSession getSessionByInventory(Inventory inventory) {
        return inventorySessionMap.get(inventory);
    }

    /**
     * 注册 Inventory 到会话的映射
     * @param inventory Inventory
     * @param session 会话
     */
    public void registerInventory(Inventory inventory, GuiSession session) {
        inventorySessionMap.put(inventory, session);
    }

    /**
     * 注销 Inventory 映射
     * @param inventory Inventory
     */
    public void unregisterInventory(Inventory inventory) {
        inventorySessionMap.remove(inventory);
    }

    /**
     * 注册表单类
     * @param formId 表单 ID
     * @param formClass 表单类
     */
    public void registerForm(String formId, Class<? extends GuiForm> formClass) {
        registeredForms.put(formId, formClass);
    }

    /**
     * 创建表单实例
     * @param formId 表单 ID
     * @return 表单实例（可能为 null）
     */
    public GuiForm createForm(String formId) {
        Class<? extends GuiForm> formClass = registeredForms.get(formId);
        if (formClass != null) {
            try {
                return formClass.getDeclaredConstructor().newInstance();
            } catch (Exception e) {
                plugin.getLogger().severe("无法创建表单实例: " + formId);
            }
        }
        return null;
    }

    /**
     * 清理超时会话（创建已超过 5 分钟）
     */
    private void cleanupTimedOutSessions() {
        long now = System.currentTimeMillis();
        long timeout = 5 * 60 * 1000L;
        activeSessions.forEach((uuid, session) -> {
            if (now - session.getCreatedAt() <= timeout) return;
            later(session, player -> {
                close(session);
                player.sendMessage("§e[GUI] 会话已超时，已自动关闭。");
            });
        });
    }

    boolean discard(GuiSession session) {
        if (!activeSessions.remove(session.getPlayerUuid(), session)) return false;
        retire(session);
        return true;
    }

    private void retire(GuiSession session) {
        session.setActive(false);
        Inventory inventory = session.getCurrentInventory();
        if (inventory != null) inventorySessionMap.remove(inventory, session);
    }

    /** Shutdown may run outside every player region. Only retire metadata here. */
    public void cleanup() {
        if (instance == this) instance = null;
        activeSessions.values().forEach(this::discard);
        inventorySessionMap.clear();
        registeredForms.clear();
    }
}
