package cn.epicmc.foundry.machine;

import cn.epicmc.foundry.api.block.BlockState;
import cn.epicmc.foundry.api.fluid.FluidStack;
import cn.epicmc.foundry.api.item.ItemKey;
import cn.epicmc.foundry.api.recipe.Batch;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

record MachineSnapshot(long energy, FluidStack feed, FluidStack product, Map<ItemKey, Integer> inputs,
                       Map<ItemKey, Integer> outputs, NamespacedKey recipe, int progress, BlockState state,
                       Batch reserved, long cost, int steps) {
    String encode() {
        var bytes = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(bytes)) {
            // Keep writing v2 for idle machines and legacy batches without pinned terms.
            out.writeInt(steps == 0 ? 2 : 3);
            out.writeLong(energy);
            writeFluid(out, feed);
            writeFluid(out, product);
            writeItems(out, inputs);
            writeItems(out, outputs);
            out.writeUTF(recipe == null ? "" : recipe.toString());
            out.writeInt(progress);
            out.writeUTF(state.name());
            out.writeBoolean(reserved != null);
            if (reserved != null) {
                writeItems(out, reserved.inputs());
                writeFluid(out, reserved.fluidInput());
                writeItems(out, reserved.outputs());
                writeFluid(out, reserved.fluidOutput());
                if (steps > 0) {
                    out.writeLong(cost);
                    out.writeInt(steps);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return Base64.getEncoder().encodeToString(bytes.toByteArray());
    }

    static MachineSnapshot decode(String encoded) {
        try (var in = new DataInputStream(new ByteArrayInputStream(Base64.getDecoder().decode(encoded)))) {
            int version = in.readInt();
            if (version < 1 || version > 3) throw new IOException("Unknown machine format");
            long energy = in.readLong();
            var feed = readFluid(in, version);
            var product = readFluid(in, version);
            var inputs = readItems(in, version);
            var outputs = readItems(in, version);
            var recipe = readKey(in);
            int progress = in.readInt();
            var state = BlockState.valueOf(in.readUTF());
            Batch reserved = null;
            if (version >= 2 && in.readBoolean()) {
                reserved = new Batch(readItems(in, version), readFluid(in, version),
                    readItems(in, version), readFluid(in, version));
                if (recipe == null || !reserved.available(inputs, feed)) throw new IOException("Invalid reservation");
            }
            long cost = version == 3 ? in.readLong() : 0;
            int steps = version == 3 ? in.readInt() : 0;
            if (version == 3 && (reserved == null || cost < 0 || steps <= progress))
                throw new IOException("Invalid batch terms");
            if (energy < 0 || progress < 0 || (progress > 0 && recipe == null)
                    || (progress == 0 && recipe != null && reserved == null) || in.available() != 0)
                throw new IOException("Invalid machine data");
            return new MachineSnapshot(energy, feed, product, inputs, outputs, recipe, progress, state, reserved, cost, steps);
        } catch (IOException e) {
            throw new IllegalArgumentException("Invalid machine snapshot", e);
        }
    }

    private static NamespacedKey readKey(DataInputStream in) throws IOException {
        String key = in.readUTF();
        if (key.isEmpty()) return null;
        var id = NamespacedKey.fromString(key);
        if (id == null) throw new IOException("Invalid key");
        return id;
    }

    private static void writeFluid(DataOutputStream out, FluidStack fluid) throws IOException {
        out.writeUTF(fluid.getType().name());
        out.writeLong(fluid.getAmount());
        out.writeUTF(fluid.isCustom() ? fluid.id().toString() : "");
    }

    private static FluidStack readFluid(DataInputStream in, int version) throws IOException {
        var carrier = Material.valueOf(in.readUTF());
        long amount = in.readLong();
        var id = version == 1 ? null : readKey(in);
        return id == null ? FluidStack.of(carrier, amount) : FluidStack.custom(id, carrier, amount);
    }

    private static void writeItems(DataOutputStream out, Map<ItemKey, Integer> items) throws IOException {
        out.writeInt(items.size());
        for (var entry : items.entrySet()) {
            var key = entry.getKey();
            out.writeUTF(key.carrier().name());
            out.writeInt(entry.getValue());
            out.writeUTF(key.customId() == null ? "" : key.customId().toString());
            var data = key.data().getBytes(StandardCharsets.UTF_8);
            out.writeInt(data.length);
            out.write(data);
        }
    }

    private static Map<ItemKey, Integer> readItems(DataInputStream in, int version) throws IOException {
        var items = new HashMap<ItemKey, Integer>();
        int size = in.readInt();
        if (size < 0 || size > in.available() / 6) throw new IOException("Invalid buffer size");
        for (int i = 0; i < size; i++) {
            Material type = Material.valueOf(in.readUTF());
            int amount = in.readInt();
            var id = version == 1 ? null : readKey(in);
            int length = version == 1 ? 0 : in.readInt();
            if (length < 0 || length > in.available()) throw new IOException("Invalid payload length");
            var key = new ItemKey(type, id, new String(in.readNBytes(length), StandardCharsets.UTF_8));
            if (amount <= 0 || items.put(key, amount) != null) throw new IOException("Invalid item entry");
        }
        return Map.copyOf(items);
    }
}
