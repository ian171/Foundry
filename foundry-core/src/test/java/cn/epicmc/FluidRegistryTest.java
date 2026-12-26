package cn.epicmc;

import cn.epicmc.foundry.api.fluid.FluidDefinition;
import cn.epicmc.foundry.api.fluid.FluidStack;
import cn.epicmc.foundry.api.registry.RegistrationException;
import cn.epicmc.foundry.core.registry.SimpleRegistryManager;
import org.bukkit.NamespacedKey;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import java.lang.reflect.Proxy;
import java.util.*;
import java.util.logging.Logger;
import static cn.epicmc.foundry.api.registry.FoundryRegistries.FLUIDS;
import static org.bukkit.Material.*;
import static org.junit.jupiter.api.Assertions.*;

class FluidRegistryTest {
    @Test void registeredFluidsUseRegistryIdentityEvenWithIdenticalMetadata() {
        var manager = new SimpleRegistryManager((Plugin) Proxy.newProxyInstance(getClass().getClassLoader(),
            new Class<?>[]{Plugin.class}, (proxy, method, args) -> Logger.getAnonymousLogger()));
        Foundry.createCoreRegistries(manager);
        var registry = manager.getMutableRegistry(FLUIDS);
        assertTrue(registry.supportsDynamicRegistration());
        var first = new NamespacedKey("demo", "iron");
        var second = new NamespacedKey("other", "iron");
        var tag = new NamespacedKey("demo", "molten");
        var properties = new HashMap<NamespacedKey, String>();
        properties.put(tag, "hot");
        var metal = new FluidDefinition(LAVA, "Iron", 0xab1234, Set.of(tag), properties);
        registry.register(first, metal);
        registry.register(second, new FluidDefinition(LAVA, "Iron", 0xab1234, Set.of(tag), properties));
        properties.clear();
        assertEquals("hot", metal.properties().get(tag));
        assertEquals(first, registry.getKey(metal).orElseThrow());
        assertThrows(RegistrationException.class, () -> registry.register(first, metal));
        var stack = FluidStack.registered(registry, first, 25);
        assertEquals(FluidStack.custom(first, LAVA, 25), stack);
        assertFalse(stack.sameFluid(FluidStack.registered(registry, second, 25)));
        assertThrows(IllegalArgumentException.class, () -> FluidStack.registered(registry, tag, 25));
    }

    @Test void invalidMetadataIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> new FluidDefinition(AIR, "Tin", 0, Set.of(), Map.of()));
        assertThrows(IllegalArgumentException.class, () -> new FluidDefinition(WATER, " ", 0, Set.of(), Map.of()));
        assertThrows(IllegalArgumentException.class, () -> new FluidDefinition(WATER, "Tin", -1, Set.of(), Map.of()));
    }
}
