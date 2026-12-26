package cn.epicmc.foundry.api.registry;

import org.bukkit.NamespacedKey;
import java.util.Map;

/** A short-lived configuration builder. Each registry may be supplied once per reload. */
public interface RegistryUpdate {
    /**
     * Set the complete desired namespace contents. An empty map removes all entries
     * of this namespace in this registry. Other namespaces are never overwritten.
     */
    <T> void set(RegistryKey<T> registry, Map<NamespacedKey, ? extends T> entries);
}
