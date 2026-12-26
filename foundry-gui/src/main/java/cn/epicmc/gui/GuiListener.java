package cn.epicmc.gui;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;

/**
 * GUI 事件监听器
 * 统一处理所有 GUI 相关的事件
 */
public class GuiListener implements Listener {

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        GuiManager manager = GuiManager.getInstance();
        Inventory top = event.getView().getTopInventory();
        GuiSession session = manager.getSessionByInventory(top);
        if (session == null) return;

        // Also block shift transfers from the bottom inventory.
        boolean cancelled = event.isCancelled();
        event.setCancelled(true);
        int slot = event.getRawSlot();
        if (cancelled || player != session.player() || slot < 0 || slot >= top.getSize()) return;
        var click = event.getClick();
        long revision = session.getRevision();
        // A button can replace or close a view. Wait until Bukkit finishes the click.
        manager.later(session, owner -> {
            if (session.getRevision() == revision && session.isViewing()) {
                session.getForm().handleClick(owner, session, slot, click);
            }
        });
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInventoryDrag(InventoryDragEvent event) {
        if (GuiManager.getInstance().getSessionByInventory(event.getView().getTopInventory()) != null) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onInventoryClose(InventoryCloseEvent event) {
        GuiManager manager = GuiManager.getInstance();
        GuiSession session = manager.getSessionByInventory(event.getInventory());
        if (session != null && event.getPlayer() == session.player() && manager.discard(session)) {
            session.getForm().notifyCancelled(session);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerQuit(PlayerQuitEvent event) {
        GuiManager manager = GuiManager.getInstance();
        GuiSession session = manager.getSession(event.getPlayer());
        if (session != null && session.player() == event.getPlayer()) manager.discard(session);
    }
}
