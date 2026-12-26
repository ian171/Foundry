package cn.epicmc;

import cn.epicmc.foundry.common.capacity.ItemCapacity;
import cn.epicmc.foundry.common.nbt.NBTUtil;
import org.bukkit.persistence.PersistentDataContainer;
import org.junit.jupiter.api.Test;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import static org.junit.jupiter.api.Assertions.*;

class EmptySlotTest {
    @Test void savingEmptySlotRemovesPreviousBytes() {
        var data = new HashMap<Object, Object>();
        var slot = NBTUtil.key("slot_0");
        data.put(slot, new byte[]{1});
        var pdc = (PersistentDataContainer) Proxy.newProxyInstance(getClass().getClassLoader(),
            new Class<?>[]{PersistentDataContainer.class}, (proxy, method, args) -> switch (method.getName()) {
                case "set" -> data.put(args[0], args[2]);
                case "remove" -> data.remove(args[0]);
                default -> throw new UnsupportedOperationException(method.getName());
            });
        new ItemCapacity(1).save(pdc);
        assertFalse(data.containsKey(slot));
    }
}
