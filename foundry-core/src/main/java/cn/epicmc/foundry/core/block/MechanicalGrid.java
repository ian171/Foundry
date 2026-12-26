package cn.epicmc.foundry.core.block;

import cn.epicmc.foundry.api.mechanical.MechanicalPart;
import cn.epicmc.foundry.api.mechanical.MechanicalPort;
import cn.epicmc.foundry.api.mechanical.MechanicalPort.State;
import cn.epicmc.foundry.api.mechanical.MechanicalPort.Status;
import cn.epicmc.foundry.storage.DatabaseManager.Position;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.function.Consumer;

import static cn.epicmc.foundry.api.mechanical.MechanicalPart.Kind.*;

/** One lock protects topology and drive state. No world, block instance or addon calls under it. */
final class MechanicalGrid {
    private final Map<Position, Port> ports = new HashMap<>();
    private long tick;

    synchronized void advance() { tick++; }

    synchronized MechanicalPort attach(Position at, MechanicalPart part) {
        var port = new Port(at, part);
        ports.put(at, port);
        neighbors(port, Port::invalidate);
        return port;
    }

    synchronized MechanicalPort get(Position at) { return ports.get(at); }

    synchronized void remove(Position at) {
        var old = ports.remove(at);
        if (old != null) old.invalidate();
    }

    private void neighbors(Port port, Consumer<Port> visit) {
        var p = port.at;
        for (var direction : port.part.faces()) {
            var face = direction.toBlockFace();
            var next = ports.get(new Position(p.world(), p.x() + face.getModX(),
                p.y() + face.getModY(), p.z() + face.getModZ()));
            if (next != null && next.part.faces().contains(direction.getOpposite())) visit.accept(next);
        }
    }

    // All members share a result. Invalidating it also covers both halves of a split.
    private static final class Component {
        final Status status;
        long expires;

        Component(Status status, long expires) {
            this.status = status;
            this.expires = expires;
        }
    }

    private Status evaluate(Port start) {
        if (!start.attached()) return new Status(State.DETACHED, 0, 0, 0);
        if (start.component != null && tick < start.component.expires) return start.component.status;

        long wind = 0, manual = 0, demand = 0, expires = Long.MAX_VALUE;
        var seen = new HashSet<Port>();
        var queue = new ArrayDeque<Port>();
        seen.add(start);
        queue.add(start);
        while (!queue.isEmpty()) {
            var port = queue.remove();
            if (port.part.kind() == LOAD) demand += port.amount;
            else if (tick < port.until) {
                expires = Math.min(expires, port.until);
                if (port.part.kind() == WINDMILL) wind += port.amount;
                else manual += port.amount;
            }
            neighbors(port, next -> {
                if (seen.add(next)) queue.add(next);
            });
        }
        long capacity = wind + manual;
        var state = capacity == 0 ? State.STOPPED : capacity < demand ? State.OVERLOADED : State.RUNNING;
        var result = new Component(new Status(state, wind, manual, demand), expires);
        for (var port : seen) port.component = result;
        return result.status;
    }

    private final class Port implements MechanicalPort {
        final Position at;
        final MechanicalPart part;
        Component component;
        int amount;
        long until;

        Port(Position at, MechanicalPart part) {
            this.at = at;
            this.part = part;
            amount = part.kind() == LOAD ? part.rating() : 0;
        }

        boolean attached() { return ports.get(at) == this; }

        void invalidate() {
            if (component != null) component.expires = 0;
        }

        @Override public MechanicalPart part() { return part; }

        @Override public Status status() {
            synchronized (MechanicalGrid.this) { return evaluate(this); }
        }

        @Override public boolean powered() {
            synchronized (MechanicalGrid.this) {
                return part.kind() == LOAD && amount > 0 && evaluate(this).running();
            }
        }

        @Override public boolean setWind(int output) {
            synchronized (MechanicalGrid.this) {
                if (!attached() || part.kind() != WINDMILL || output < 0 || output > part.rating()) return false;
                if (output != amount || tick >= until) invalidate();
                amount = output;
                until = output == 0 ? 0 : tick + part.durationTicks();
                return true;
            }
        }

        @Override public boolean turn() {
            synchronized (MechanicalGrid.this) {
                if (!attached() || part.kind() != CRANK || tick < until) return false;
                amount = part.rating();
                until = tick + part.durationTicks();
                invalidate();
                return true;
            }
        }

        @Override public boolean setDemand(int demand) {
            synchronized (MechanicalGrid.this) {
                if (!attached() || part.kind() != LOAD || demand < 0 || demand > part.rating()) return false;
                if (amount != demand) invalidate();
                amount = demand;
                return true;
            }
        }
    }
}
