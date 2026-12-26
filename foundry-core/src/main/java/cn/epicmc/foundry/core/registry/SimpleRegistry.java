package cn.epicmc.foundry.core.registry;

import cn.epicmc.foundry.api.registry.*;
import org.bukkit.NamespacedKey;
import java.util.*;

/** Stable handle to the latest immutable snapshot, including after an addon reload. */
public class SimpleRegistry<T> implements MutableRegistry<T> {
    private final RegistryKey<T> key;
    private final boolean dynamic;
    private final RegistryStore store;
    private volatile boolean frozen;

    public SimpleRegistry(RegistryKey<T> key) { this(key, false); }

    public SimpleRegistry(RegistryKey<T> key, boolean dynamic) {
        this(key, dynamic, new RegistryStore());
    }

    SimpleRegistry(RegistryKey<T> key, boolean dynamic, RegistryStore store) {
        this.key = Objects.requireNonNull(key);
        this.dynamic = dynamic;
        this.store = store;
    }

    public void register(NamespacedKey id, T value) {
        write(id, Objects.requireNonNull(value), false);
    }

    public void replace(NamespacedKey id, T value) {
        write(id, Objects.requireNonNull(value), true);
    }

    public void unregister(NamespacedKey id) {
        write(id, null, true);
    }

    private void write(NamespacedKey id, T value, boolean existing) {
        Objects.requireNonNull(id);
        if (existing && !dynamic) throw new IllegalStateException("Not dynamic: " + key);
        store.write(key, id, value, existing, () -> {
            if (frozen && !dynamic) throw new RegistryFrozenException(key, id);
        });
    }

    public Optional<T> get(NamespacedKey id) {
        return Optional.ofNullable(store.view(key).entries().get(id));
    }

    public Collection<T> values() { return store.view(key).entries().values(); }
    public Collection<NamespacedKey> keys() { return store.view(key).entries().keySet(); }
    public boolean contains(NamespacedKey id) { return store.view(key).entries().containsKey(id); }
    public Optional<NamespacedKey> getKey(T value) {
        return Optional.ofNullable(store.view(key).reverse().get(value));
    }
    public RegistryKey<T> getRegistryKey() { return key; }
    public int size() { return store.view(key).entries().size(); }
    public long revision() { return store.view(key).revision(); }
    public boolean isOpen() { return !store.closed() && (!frozen || dynamic); }
    public void freeze() { synchronized (store) { frozen = true; } }
    public boolean supportsDynamicRegistration() { return dynamic; }

    @Override public String toString() {
        return "SimpleRegistry{key=" + key + ", size=" + size() + ", revision=" + revision() + "}";
    }
}
