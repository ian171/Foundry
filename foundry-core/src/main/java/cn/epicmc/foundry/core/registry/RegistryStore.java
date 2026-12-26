package cn.epicmc.foundry.core.registry;

import cn.epicmc.foundry.api.annotations.FoundryItem;
import cn.epicmc.foundry.api.block.BlockDefinition;
import cn.epicmc.foundry.api.item.ItemDefinition;
import cn.epicmc.foundry.api.machine.MachineDefinition;
import cn.epicmc.foundry.api.recipe.Recipe;
import cn.epicmc.foundry.api.registry.*;
import org.bukkit.NamespacedKey;

import java.util.*;
import java.util.logging.Level;
import java.util.logging.Logger;
import static cn.epicmc.foundry.api.registry.FoundryRegistries.*;

/** One volatile publication for all forward and reverse indexes owned by a manager. */
final class RegistryStore {
    record View<T>(long revision, Map<NamespacedKey, T> entries, Map<T, NamespacedKey> reverse) {}
    private static final View<?> EMPTY = new View<>(0, Map.of(), Map.of());
    private volatile Map<RegistryKey<?>, View<?>> live = Map.of();
    private volatile boolean closed;
    private volatile Runnable blocksChanged = () -> {};

    boolean closed() { return closed; }
    synchronized void close() { closed = true; blocksChanged = () -> {}; }
    void onBlocksChanged(Runnable callback) { blocksChanged = Objects.requireNonNull(callback); }

    @SuppressWarnings("unchecked")
    private static <T> View<T> read(Map<RegistryKey<?>, View<?>> views, RegistryKey<T> key) {
        return (View<T>) views.getOrDefault(key, EMPTY);
    }

    <T> View<T> view(RegistryKey<T> key) { return read(live, key); }

    private static <T> View<T> build(RegistryKey<T> key, View<T> old, Map<NamespacedKey, T> entries) {
        Map<T, NamespacedKey> reverse = new HashMap<>();
        entries.forEach((id, value) -> {
            key.getType().cast(value);
            if ((value instanceof Recipe r && !id.equals(r.id()))
                    || (value instanceof BlockDefinition b && !id.equals(b.getId()))
                    || (value instanceof ItemDefinition i && !id.equals(i.getId())))
                throw new IllegalArgumentException("Definition ID does not match " + id);
            if (value instanceof BlockDefinition block && old.entries().get(id) instanceof BlockDefinition previous
                    && (block.getBaseMaterial() != previous.getBaseMaterial()
                    || (block instanceof MachineDefinition) != (previous instanceof MachineDefinition)
                    || block.isMachine() != previous.isMachine()))
                throw new IllegalArgumentException("Block carrier or machine kind changed: " + id);
            if (reverse.put(value, id) != null)
                throw new RegistrationException("Duplicate value in " + key, id);
        });
        return new View<>(old.revision() + 1, Map.copyOf(entries), Map.copyOf(reverse));
    }

    private void notifyBlocks() {
        try {
            blocksChanged.run();
        } catch (RuntimeException ex) {
            Logger.getLogger("Foundry").log(Level.SEVERE, "Registry committed but restore scheduling failed", ex);
        }
    }

    <T> void write(RegistryKey<T> key, NamespacedKey id, T value, boolean existing, Runnable check) {
        synchronized (this) {
            if (closed) throw new IllegalStateException("Registry manager shut down");
            check.run();
            var base = live;
            var old = read(base, key);
            if (old.entries().containsKey(id) != existing)
                throw new RegistrationException(existing ? "Missing key" : "Key already registered", id);
            var entries = new HashMap<>(old.entries());
            if (value == null) entries.remove(id);
            else entries.put(id, value);
            var next = new HashMap<>(base);
            next.put(key, build(key, old, entries));
            // Addon getters and hashCode can re-enter registration.
            if (base != live || closed) throw new ConcurrentModificationException("Registry changed during write");
            check.run();
            live = Map.copyOf(next);
        }
        if (key.equals(BLOCKS)) notifyBlocks();
    }

    Update begin(String namespace) {
        if (closed) throw new IllegalStateException("Registry manager shut down");
        return new Update(live, namespace);
    }

    /** Prepare away from the publication lock and reject stale concurrent edits. */
    final class Update {
        private final Map<RegistryKey<?>, View<?>> base;
        private final String namespace;
        private final Map<RegistryKey<?>, View<?>> staged = new HashMap<>();

        private Update(Map<RegistryKey<?>, View<?>> base, String namespace) {
            this.base = base;
            this.namespace = namespace;
        }

        <T> void set(RegistryKey<T> key, Map<NamespacedKey, ? extends T> incoming) {
            if (staged.containsKey(key)) throw new IllegalArgumentException("Repeated registry: " + key);
            var old = read(base, key);
            var entries = new HashMap<>(old.entries());
            entries.keySet().removeIf(id -> id.getNamespace().equals(namespace));
            incoming.forEach((id, value) -> {
                if (!id.getNamespace().equals(namespace))
                    throw new IllegalArgumentException("Outside namespace " + namespace + ": " + id);
                entries.put(id, Objects.requireNonNull(value));
            });
            staged.put(key, build(key, old, entries));
        }

        void commit() {
            if (staged.isEmpty()) return;
            var next = new HashMap<>(base);
            next.putAll(staged);
            validateReferences(next);
            synchronized (RegistryStore.this) {
                if (closed) throw new IllegalStateException("Registry manager shut down");
                if (base != live) throw new ConcurrentModificationException("Registry changed during reload");
                live = Map.copyOf(next);
            }
            if (staged.containsKey(BLOCKS)) notifyBlocks();
        }

        private void validateReferences(Map<RegistryKey<?>, View<?>> next) {
            var blocks = read(next, BLOCKS).entries();
            var removed = new HashSet<>(read(base, BLOCKS).entries().keySet());
            removed.removeAll(blocks.keySet());
            // Ignore unresolved references in unrelated addons during their own startup.
            for (Recipe recipe : read(next, RECIPES).entries().values()) {
                if (!removed.contains(recipe.machine()) && !(staged.containsKey(RECIPES)
                        && namespace.equals(recipe.id().getNamespace()))) continue;
                if (!(blocks.get(recipe.machine()) instanceof MachineDefinition))
                    throw new IllegalArgumentException("Missing machine for " + recipe.id() + ": " + recipe.machine());
            }
            for (ItemDefinition item : read(next, ITEMS).entries().values()) {
                boolean supplied = staged.containsKey(ITEMS) && namespace.equals(item.getId().getNamespace());
                if (!supplied && removed.isEmpty()) continue;
                var target = item.getBlockDefinition();
                var annotation = item.getClass().getAnnotation(FoundryItem.class);
                if (target == null && annotation != null && !annotation.placesBlock().isBlank())
                    target = Objects.requireNonNull(NamespacedKey.fromString(annotation.placesBlock()));
                if (!supplied && !removed.contains(target)) continue;
                if ((item.isBlockItem() && target == null) || (target != null && !blocks.containsKey(target)))
                    throw new IllegalArgumentException("Missing block for " + item.getId() + ": " + target);
            }
        }
    }
}
