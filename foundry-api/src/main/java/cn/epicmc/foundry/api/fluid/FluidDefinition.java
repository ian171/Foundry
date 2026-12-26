package cn.epicmc.foundry.api.fluid;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;

import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Immutable metadata for one entry in FoundryRegistries.FLUIDS. The registry owns the ID.
 * Distinct definitions may share all display properties without aliasing the reverse index.
 * Amounts are in mB (1000 mB per bucket), independently of display units.
 */
public final class FluidDefinition {
    private final Material carrier;
    private final String displayName;
    private final int rgb;
    private final Set<NamespacedKey> tags;
    private final Map<NamespacedKey, String> properties;

    public FluidDefinition(Material carrier, String displayName, int rgb,
                           Set<NamespacedKey> tags, Map<NamespacedKey, String> properties) {
        this.carrier = Objects.requireNonNull(carrier);
        this.displayName = Objects.requireNonNull(displayName);
        if (carrier == Material.AIR || displayName.isBlank() || rgb < 0 || rgb > 0xffffff)
            throw new IllegalArgumentException("Invalid fluid carrier, display name or RGB value");
        this.rgb = rgb;
        this.tags = Set.copyOf(tags);
        this.properties = Map.copyOf(properties);
    }

    public Material carrier() { return carrier; }
    public String displayName() { return displayName; }
    public int rgb() { return rgb; }
    public Set<NamespacedKey> tags() { return tags; }
    public Map<NamespacedKey, String> properties() { return properties; }
}
