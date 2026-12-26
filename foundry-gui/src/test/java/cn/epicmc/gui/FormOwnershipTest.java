package cn.epicmc.gui;

import org.junit.jupiter.api.Test;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class FormOwnershipTest {
    @Test void wizardCanRevisitAStepButAnotherPlayerCannotReuseIt() {
        var owner = new AtomicReference<UUID>();
        var id = UUID.randomUUID();
        GuiManager.bind(owner, id);
        GuiManager.bind(owner, UUID.fromString(id.toString()));
        assertThrows(IllegalStateException.class, () -> GuiManager.bind(owner, UUID.randomUUID()));
        assertEquals(id, owner.get());
    }
}
