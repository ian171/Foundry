package cn.epicmc.gui;

import cn.epicmc.foundry.api.FoundryAPI;
import org.bukkit.Bukkit;
import org.bukkit.Location;

import java.util.Optional;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

/** Only the region task may resolve a device. Never send a live device back to the player. */
record DeviceInteraction(Predicate<Location> owned, Function<Location, Optional<UUID>> lookup) {
    static final DeviceInteraction LIVE = new DeviceInteraction(Bukkit::isOwnedByCurrentRegion, FoundryAPI::getBlockId);

    <T> void dispatch(Location location, UUID expectedId, BooleanSupplier current,
                      BiConsumer<Location, Runnable> region, Consumer<Runnable> player,
                      Function<Location, T> action, Consumer<Optional<T>> reply) {
        if (!current.getAsBoolean()) return;
        Location target = location.clone();
        region.accept(target, () -> {
            if (!current.getAsBoolean()) return;
            Optional<T> result = apply(target, expectedId, action);
            player.accept(() -> {
                if (current.getAsBoolean()) reply.accept(result);
            });
        });
    }

    private <T> Optional<T> apply(Location target, UUID expectedId, Function<Location, T> action) {
        if (!owned.test(target)
                || !target.getWorld().isChunkLoaded(target.getBlockX() >> 4, target.getBlockZ() >> 4)
                || lookup.apply(target).filter(expectedId::equals).isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(action.apply(target));
    }
}
