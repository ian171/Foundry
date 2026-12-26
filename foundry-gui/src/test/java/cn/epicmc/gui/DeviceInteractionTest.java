package cn.epicmc.gui;

import org.bukkit.Location;
import org.bukkit.World;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayDeque;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class DeviceInteractionTest {
    private final ArrayDeque<Runnable> region = new ArrayDeque<>();
    private final ArrayDeque<Runnable> player = new ArrayDeque<>();
    private final UUID expected = UUID.randomUUID();
    private UUID placed = expected;
    private boolean active = true, owned = true, loaded = true;
    private int reads, lookups, actions;
    private Optional<Integer> result;

    private final World world = (World) Proxy.newProxyInstance(getClass().getClassLoader(),
            new Class<?>[]{World.class}, (proxy, method, args) -> {
                if (!method.getName().equals("isChunkLoaded")) throw new AssertionError(method);
                assertArrayEquals(new Object[]{-1, 2}, args);
                reads++;
                return loaded;
            });

    private void click() {
        var at = new Location(world, -1, 64, 32);
        var interaction = new DeviceInteraction(target -> owned, target -> {
            lookups++;
            return Optional.ofNullable(placed);
        });
        interaction.dispatch(at, expected, () -> active, (target, task) -> region.add(task),
                player::add, target -> {
                    actions++;
                    return target.getBlockX();
                }, value -> result = value);
        at.setX(1000);
    }

    @Test void copiesCoordinatesAndReturnsOnlyOnPlayerQueue() {
        click();
        assertEquals(0, reads);
        region.remove().run();
        assertEquals(1, actions);
        assertNull(result);
        player.remove().run();
        assertEquals(Optional.of(-1), result);
    }

    @Test void wrongRegionNeverTouchesWorld() {
        owned = false;
        rejected();
        assertEquals(0, reads);
        assertEquals(0, lookups);
    }

    @Test void unloadedChunkNeverResolvesDevice() {
        loaded = false;
        rejected();
        assertEquals(0, lookups);
    }

    @Test void replacementAndRemovalAreCheckedAtExecution() {
        click();
        placed = UUID.randomUUID();
        expectRejection();
        placed = null;
        rejected();
    }

    private void rejected() {
        click();
        expectRejection();
    }

    private void expectRejection() {
        region.remove().run();
        player.remove().run();
        assertEquals(Optional.empty(), result);
        assertEquals(0, actions);
    }

    @Test void retiringBeforeExecutionDropsRequest() {
        click();
        active = false;
        region.remove().run();
        assertEquals(0, reads);
        assertTrue(player.isEmpty());
        click();
        assertTrue(region.isEmpty());
    }

    @Test void retiringAfterExecutionDropsReply() {
        click();
        region.remove().run();
        active = false;
        player.remove().run();
        assertEquals(1, actions);
        assertNull(result);
    }
}
