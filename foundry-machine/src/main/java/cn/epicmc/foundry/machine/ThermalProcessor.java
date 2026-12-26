package cn.epicmc.foundry.machine;

import cn.epicmc.foundry.api.FoundryAPI;
import cn.epicmc.foundry.api.block.BlockState;
import cn.epicmc.foundry.api.capability.*;
import cn.epicmc.foundry.api.machine.*;
import cn.epicmc.foundry.api.recipe.Recipe;
import cn.epicmc.foundry.api.thermal.*;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;

import java.io.*;
import java.util.*;
import java.util.function.Function;
import java.util.function.Predicate;

import static cn.epicmc.foundry.api.capability.FoundryCapabilities.*;

/** Optional thermal attachments to the standard region-ticked processor. */
public final class ThermalProcessor extends ProcessingMachine {
    private static final String PREFIX = "thermal1:";
    private final HeatBuffer heat;
    private final Radiator radiator;
    private final Set<CapabilityKey<?>> capabilities;

    public static ProcessingMachine create(UUID id, NamespacedKey key, Location at, MachineDefinition definition) {
        var heat = definition.heatSpec();
        var radiator = definition.radiatorSpec();
        if (heat == null && radiator == null)
            return new ProcessingMachine(id, key, at, definition.machineSpec());
        return new ThermalProcessor(id, key, at, definition.machineSpec(), heat, radiator);
    }

    private ThermalProcessor(UUID id, NamespacedKey key, Location at, MachineSpec spec,
                             HeatSpec heatSpec, RadiatorSpec radiatorSpec) {
        super(id, key, at, spec);
        heat = heatSpec == null ? null : new HeatBuffer(heatSpec);
        radiator = radiatorSpec == null ? null : new Radiator(radiatorSpec);
        var keys = new HashSet<>(super.getCapabilities());
        if (heat != null) keys.add(HEAT);
        if (radiator != null) keys.add(RADIATOR);
        capabilities = Set.copyOf(keys);
    }

    @Override public Set<CapabilityKey<?>> getCapabilities() { return capabilities; }

    @Override public <T extends Capability> Optional<T> getCapability(CapabilityKey<T> key, Direction side) {
        if (key.equals(HEAT)) return Optional.ofNullable(key.getType().cast(heat));
        if (key.equals(RADIATOR)) return Optional.ofNullable(key.getType().cast(radiator));
        return super.getCapability(key, side);
    }

    @Override public void tick(Collection<Recipe> recipes) {
        if (getState() == BlockState.DISABLED || getState() == BlockState.ERROR) return;
        if (radiator != null && radiator.ready()) {
            radiator.advance(interval(), localTargets(getLocation(), radiator.spec(),
                Bukkit::isOwnedByCurrentRegion, FoundryAPI::getMachine));
        }
        if (heat != null) {
            heat.advance(interval());
            if (!heat.canProcess()) {
                setState(BlockState.PAUSED);
                return;
            }
        }
        super.tick(recipes);
    }

    /** Resolve only indexed machines. Never get a block or load terrain to find a heat source. */
    static List<HeatBuffer> localTargets(Location at, RadiatorSpec spec, Predicate<Location> owned,
                                         Function<Location, Optional<Machine>> lookup) {
        var targets = new ArrayList<HeatBuffer>();
        for (int x = spec.firstOffset(); x <= spec.lastOffset(); x++) {
            for (int z = spec.firstOffset(); z <= spec.lastOffset(); z++) {
                if (x == 0 && z == 0) continue;
                var target = at.clone().add(x, 0, z);
                if (!owned.test(target)) continue;
                lookup.apply(target).flatMap(m -> m.getCapability(HEAT, Direction.UNKNOWN)).ifPresent(targets::add);
            }
        }
        return targets;
    }

    /** Envelope leaves the base processor's versioned payload untouched. */
    @Override public String snapshot() {
        var bytes = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(bytes)) {
            out.writeBoolean(heat != null);
            if (heat != null) {
                var state = heat.snapshot();
                out.writeInt(state.stored());
                out.writeInt(state.lossCarry());
                out.writeInt(state.yieldQl());
                out.writeInt(state.duration());
                out.writeInt(state.elapsed());
                out.writeInt(state.released());
            }
            out.writeBoolean(radiator != null);
            if (radiator != null) {
                var state = radiator.snapshot();
                out.writeInt(state.waterMb());
                out.writeInt(state.activeTicks());
                out.writeInt(state.carry());
                out.writeInt(state.cursor());
            }
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
        return PREFIX + Base64.getEncoder().encodeToString(bytes.toByteArray()) + ":" + super.snapshot();
    }

    @Override public void loadSnapshot(String payload) {
        var nextHeat = heat == null ? null : new HeatBuffer(heat.spec());
        var nextRadiator = radiator == null ? null : new Radiator(radiator.spec());
        if (payload.startsWith(PREFIX)) {
            int separator = payload.indexOf(':', PREFIX.length());
            if (separator < 0) throw new IllegalArgumentException("Missing processor snapshot");
            var bytes = Base64.getDecoder().decode(payload.substring(PREFIX.length(), separator));
            try (var in = new DataInputStream(new ByteArrayInputStream(bytes))) {
                if (in.readBoolean()) {
                    if (nextHeat == null) throw new IOException("Cannot discard a heat buffer");
                    nextHeat.restore(new HeatBuffer.State(in.readInt(), in.readInt(), in.readInt(),
                        in.readInt(), in.readInt(), in.readInt()));
                }
                if (in.readBoolean()) {
                    if (nextRadiator == null) throw new IOException("Cannot discard a radiator");
                    nextRadiator.restore(new Radiator.State(in.readInt(), in.readInt(), in.readInt(), in.readInt()));
                }
                if (in.available() != 0) throw new IOException("Trailing thermal data");
            } catch (IOException ex) {
                throw new IllegalArgumentException("Invalid thermal state", ex);
            }
            payload = payload.substring(separator + 1);
        }
        super.loadSnapshot(payload);
        if (heat != null) heat.restore(nextHeat.snapshot());
        if (radiator != null) radiator.restore(nextRadiator.snapshot());
    }
}
