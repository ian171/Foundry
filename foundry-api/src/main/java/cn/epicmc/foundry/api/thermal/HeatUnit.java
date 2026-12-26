package cn.epicmc.foundry.api.thermal;

import cn.epicmc.foundry.api.util.Unit;
import cn.epicmc.foundry.api.util.UnitCategory;
import org.bukkit.NamespacedKey;
import java.util.Objects;

/** Integral multiples of the base heat unit. No conversion to EU or temperature. */
public record HeatUnit(NamespacedKey id, String name, String symbol, long qlPerUnit) implements Unit {
    public static final HeatUnit QL = new HeatUnit(new NamespacedKey("foundry", "ql"), "Heat", "ql", 1);

    public HeatUnit {
        Objects.requireNonNull(id);
        if (name.isBlank() || symbol.isBlank() || qlPerUnit <= 0)
            throw new IllegalArgumentException("Invalid heat unit");
    }

    public NamespacedKey getId() { return id; }
    public String getName() { return name; }
    public String getSymbol() { return symbol; }
    public UnitCategory getCategory() { return UnitCategory.HEAT; }
    public long toQl(long units) { return Math.multiplyExact(units, qlPerUnit); }
}
