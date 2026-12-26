# Mechanical power

Implement `MechanicalDefinition` alongside a registered block or machine definition.
Foundry calls `mechanicalPart(instance)` on placement and restoration. Return a
stable layout from local data. Keep orientation in restorable instance data or
use a separate definition per orientation. A definition without this interface
keeps its existing behavior.

For example, four definitions can each return one of these parts. Directions
are faces of the block itself. The shaft joins all three faces.

```java
import static cn.epicmc.foundry.api.capability.Direction.*;
import static cn.epicmc.foundry.api.mechanical.MechanicalPart.*;

// At (0, 0, 0)
var mill = windmill(EAST, 8, 40);
// At (1, 0, 0)
var junction = shaft(WEST, EAST, UP);
// At (1, 1, 0)
var handle = crank(DOWN, 4, 20);
// At (2, 0, 0)
var press = load(WEST, 12);
```

On the mill's owning region, sample the addon's wind and structure rules more
often than the timeout (e.g. every 10 ticks). Obtain the port once per loaded
lifetime. Cancel the sampling task when the port detaches.

```java
var port = FoundryAPI.getMechanicalPort(millLocation).orElseThrow();
// In each sample callback for this instance, with measuredOutput in [0, 8]
boolean accepted = port.setWind(rotorClear ? measuredOutput : 0);
```

Zero stops the mill immediately. A missed refresh stops it at the timeout.
A permitted main-hand right click turns a crank. Addons can also call
`turn()` directly. A second turn during a pulse returns false and cannot
extend it. Both durations count global scheduler ticks, including stalled
time. A pulse starting at tick T lasts through T + duration - 1.

## Transmission and load

Only opposing open faces on adjacent loaded blocks in one world connect.
Each source and load has one terminal. Shafts can branch and form loops.
Each block contributes once. Ratings are instantaneous integer capacity or
demand in the same addon-defined units. There is no storage, loss, EU or
heat conversion. `status()` reports total wind, manual output and demand.
Results are shared across a connected component until a change or expiry.

Loads start at rated demand. Use `setDemand(0)` to disengage and request
up to the rating to reengage. Invalid inputs and wrong roles return false
without changing the previous value. Zero supply stops the network.
Demand above supply stalls every load. Equality runs all engaged loads.
In the example, full wind needs one crank pulse to run the press at 12.
Lowering demand to 8 lets wind alone run it.

Foundry checks `powered()` before each scheduled machine tick for a load.
While stopped, the machine skips processing and keeps progress and inventory.
Existing EU costs still apply. Drive demand changes from an external region
task or interaction so a paused machine can resume. Direct calls to
`MachineRuntime.tick` bypass scheduling.

## Folia and lifecycle

Resolve locations and interact with machines on their owning region.
The global task only advances a counter. Port methods synchronize access to
coordinates, topology and numeric data. They never schedule or touch a world.
A status is a snapshot. An already admitted operation can finish after a
remote change. Recheck at each operation.

For a separate pump or powered cooler, publish the current decision on the
consumer's region before every operation, including false on loss of supply.
For example, with a captured load port and a pump UUID or a local radiator
from the respective optional APIs:

```java
network.setPowered(pumpId, pumpPort.powered());
cooler.setPowered(coolerPort.powered() && coolerPort.status().wind() > 0);
```

Use a dedicated wind-only shaft if manual power must never contribute.
These adapters belong to the addon. Do not rely on a previously latched
boolean or update a different region's block from a source callback.

Breaking, replacing, unloading or clearing a block detaches its handle.
A detached port reports DETACHED and rejects all writes, even after the
same UUID reloads. Reacquire ports after restoration. Sources restart at
zero and loads at rated demand. No mechanical state is written to SQLite.
