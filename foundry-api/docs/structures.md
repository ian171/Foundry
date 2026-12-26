# Multiblock checks

Define only the positions that matter. Offsets are relative to the anchor block
and authored facing north. Positive X is right, positive Y is up and negative Z
is forward. Include the origin explicitly to check the controller itself.

```java
import cn.epicmc.foundry.api.FoundryAPI;
import cn.epicmc.foundry.api.capability.Direction;
import cn.epicmc.foundry.api.structure.StructurePattern;
import cn.epicmc.foundry.api.structure.StructurePattern.Cell;
import java.util.List;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;

var pattern = new StructurePattern(List.of(
    Cell.foundry(0, 0, 0, new NamespacedKey("example", "controller")),
    Cell.vanilla(0, 1, -1, Material.GLASS)
));

// In an event or region task that owns anchor, east puts the glass at (+1, +1, 0).
var result = FoundryAPI.checkStructure(anchor, Direction.EAST, pattern);
if (result.matched()) {
    // Perform the region-local operation here.
}
```

Reuse small patterns. Each check visits cells in declaration order until the
first failure. Put cheap, frequently failing requirements first. Custom cell
predicates must be pure and thread-safe. They receive only material and the
optional loaded Foundry definition key. A vanilla rule excludes live Foundry
instances. A carrier awaiting restoration without a loaded instance is visible
as its world material. Require the definition key for custom parts.

| Status | Meaning |
| --- | --- |
| MATCH | All specified cells matched during this call. Recheck before later use. |
| MISMATCH | Inspect actual() and cell() for the observed sample and failed rule. |
| NOT_OWNED | Anchor or cell is outside the current Folia region. |
| UNLOADED | The owned chunk is not loaded. Retry after loading. |
| OUT_OF_BOUNDS | Rotation or addition overflowed, or the cell exceeds build height. |
| STALE_INSTANCE | A loaded instance is invalid, lacks a definition or has the wrong carrier. |

The failed cell retains its original offset. Use offset().rotate(facing) to locate
it. Anchor access failures have no cell. The check never loads chunks, waits on
other regions, caches a formed state or reserves blocks. A pattern spanning
independent regions cannot be certified by this synchronous check.
