# Heat, fuel and local cooling

The API is opt-in. All operations on a live machine belong on its owning region.
The heat unit is ql. A game minute is 1200 loaded ticks. Heat is neither EU nor a
temperature scale. Foundry registers HeatUnit.QL in HEAT_UNITS. An addon can
register other whole multiples, with checked conversion through toQl.

## Furnace

Override heatSpec on a MachineDefinition using the standard processor. The
example below uses a minimum of 10 ql and a loss of 2 ql per game minute.
These are example settings, not global defaults.

```java
@Override public HeatSpec heatSpec() {
    return new HeatSpec(500, 10, 300, 375, 2, true);
}
```

Here 10–300 ql is stable, 301–375 signals a warning, and 376–500 is overheated.
The final flag pauses processing above the warning limit. A high furnace could
use stable and warning limits of 1000 and 1375. Use HeatBuffer.onChange to
observe transitions and implement visuals or other responses in the addon.
The callback runs synchronously after a real change. Keep it side-effect free
with respect to the buffers. Restore does not replay notifications.

The thermal processor advances passive loss and then fuel once per machine
interval before the regular recipe step. Below minimum or during a configured
overheat pause the machine keeps heating and cooling but spends no recipe energy.
Disabled and error states suspend automatic updates. External insert, extract
and transferTo support simulation. Both endpoints of a transfer must be owned
by the current region. The caller controls any conversion from other energy types.

## Fuel admission

```java
var fuels = FoundryAPI.getRegistryManager().getMutableRegistry(FoundryRegistries.FUELS);
var lignite = new NamespacedKey("demo", "lignite");
fuels.register(lignite, new Fuel(20, 100)); // 20 ql over 100 ticks
var heat = machine.getCapability(FoundryCapabilities.HEAT, Direction.UNKNOWN).orElseThrow();
int consumed = heat.igniteFromInput(fuels, machine, itemKey, false);
```

Only registered items burn. Register vanilla fuels by their material key and
custom items by their exact ID. Use a separate Fuel instance per ID. Unknown
custom IDs do not inherit their carrier's fuel rating. Mark addon explosives
with the third constructor argument set to true. Marked fuels, TNT, TNT minecarts,
end crystals and fireworks are rejected.

The addon decides when to ignite fuel. igniteFromInput withdraws one exact item
itself and honors input reservations. For a separate slot, call offerFuel and remove
exactly the accepted count yourself. A simulation passes true and consumes nothing.
One charge burns at a time. A full buffer retains the unpaid heat until space opens.
A running charge retains its yield and duration across configuration changes.

## Radiator

Override radiatorSpec on a machine definition. For example, use one of:

```java
new RadiatorSpec(3, 20, 1000, 36000, false); // 3x3, 30 active minutes
new RadiatorSpec(10, 25, 1000, 0, true);    // powered continuous circulation
```

Access FoundryCapabilities.RADIATOR. Fill with vanilla WATER in mB using
radiator.fill(stack, simulate). This is a dedicated coolant reservoir, separate
from process tanks. Rate is ql per 1000 mB per game minute, scaled by actual
water. A finite charge expires as a whole after the configured active ticks.
Adding more water does not reset its age. Zero lifetime is only allowed for
powered circulation. The addon supplies setPowered when live power changes,
including after restore. Idle and unpowered periods do not bank cooling time.

The standard processor checks indexed machines at the same Y in the square
footprint, skipping itself and locations outside the current region. Even widths
use offsets -width/2 through width/2-1. No terrain is loaded. Cooling is shared
among hot targets, with surplus redistributed and integer remainders rotated.
Custom runtimes may instead pass their own region-owned targets to advance.

## Storage

Opted-in standard machines wrap the ordinary processor payload with a thermal1
envelope. It preserves charge progress, heat, fractional losses, coolant, active
time and cooling carry. Power must be reasserted. Existing plain snapshots load
with cold, empty attachments. Removing an attachment from a saved machine requires
migration. Back up blocks.db before deployment because older builds cannot read
the envelope. Machines without attachments keep their original processor format.
Custom runtimes that bypass the standard factory must save and restore the
component State records and drive advance themselves.
