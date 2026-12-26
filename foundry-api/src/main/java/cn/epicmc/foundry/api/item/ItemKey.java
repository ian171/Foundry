package cn.epicmc.foundry.api.item;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import java.util.Base64;
import java.util.Objects;

/** Exact buffer identity. Resolvers may match just id, then consume the exact supplied key. */
public record ItemKey(Material carrier, NamespacedKey customId, String data) {
    public ItemKey {
        Objects.requireNonNull(carrier);
        Objects.requireNonNull(data);
        if (carrier == Material.AIR) throw new IllegalArgumentException("Empty ingredient");
    }

    public static ItemKey vanilla(Material type) { return new ItemKey(type, null, ""); }

    /** Capture a single item's PDC and components using the public Paper API on its owning region. */
    public static ItemKey capture(ItemStack stack) {
        ItemStack one = stack.clone();
        one.setAmount(1);
        if (!one.hasItemMeta()) return vanilla(one.getType());
        return new ItemKey(one.getType(), AbstractItem.getFoundryId(one),
            Base64.getEncoder().encodeToString(one.serializeAsBytes()));
    }

    public ItemStack restore() {
        if (data.isEmpty()) {
            if (customId != null) throw new IllegalStateException("Use the item registry for an ID-only key");
            return new ItemStack(carrier);
        }
        return ItemStack.deserializeBytes(Base64.getDecoder().decode(data));
    }

    public boolean plain() { return customId == null && data.isEmpty(); }
}
