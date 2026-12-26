# Folia GUI interactions

Foundry starts the GUI manager and listener. Create a separate form and wizard per player.
Call `GuiManager.getInstance().openForm(player, form)` on the entity scheduler or in a
player-owned event that allows inventory changes. Opening from the wrong region fails
immediately. Clicks are cancelled and dispatched on the next player tick. Changing pages
invalidates queued clicks. Same-size refreshes update the open inventory in place.

## Device button

Capture the block location and Foundry instance UUID on the device region when binding
a button. Resolve the current session on the player region. In this example `at` is a
private copy of the location and `id` is the UUID from `FoundryAPI.getBlockId(at)`.

```java
button.onClick(player -> {
    GuiSession session = GuiManager.getInstance().getSession(player);
    if (session == null) return;
    session.interact(at, id,
        target -> target.getBlock().getType().name(),
        result -> player.sendMessage(result.orElse("Device unavailable")));
});
```

The first callback runs on the device region after checking ownership, chunk availability
and the current instance UUID. Check any additional device rules there before mutation.
Keep player permissions and inventory access on the player region. Return a non-null
immutable value. Never pass a machine, inventory or live block back to the player.
The second callback receives an empty optional if validation fails. Retiring the session
drops pending work and late replies. An operation already executing can still commit.

Use `session.refresh()` or `session.close()` from other regions. Both target the original
session. Form elements, results and session data belong to the player thread. A manual
close invokes the cancellation callback during the close event, so schedule any new
window on the next player tick. Shutdown clears references without accessing inventories.

## Verification

Run `gradlew :foundry-gui:test` for deterministic queue and ownership tests.
For a Folia smoke test, use the same complete plugin JAR on Java 21 and 25.
Keep a registered test device loaded far from spawn. Verify that the player thread
does not own the target and the device thread does not own the player. Click the
button, request a refresh from the device region, replace the device at the same
coordinates and retry the original UUID. Expect one successful action and one empty
reply. Request a close from the global scheduler, open a second form and verify old
session calls leave it intact. Close it from the client and stop with a third form open.
