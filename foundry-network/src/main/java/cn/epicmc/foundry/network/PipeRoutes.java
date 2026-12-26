package cn.epicmc.foundry.network;

import cn.epicmc.foundry.api.capability.Direction;
import cn.epicmc.foundry.api.capability.PortMode;
import cn.epicmc.foundry.api.network.Pipe;

import java.util.*;

/** Loaded topology only. Node identity changes on unload, replacement and power changes. */
public final class PipeRoutes {
    public record Pos(UUID world, int x, int y, int z) {
        Pos next(Direction d) {
            var face = d.toBlockFace();
            return new Pos(world, x + face.getModX(), y + face.getModY(), z + face.getModZ());
        }
    }

    public record Node(UUID id, Pos at, Pipe pipe, Map<Direction, PortMode> ports) {
        boolean open(Direction face, boolean output) {
            if (ports == null) return true;
            var mode = ports.getOrDefault(face, PortMode.CLOSED);
            return output ? mode.supplies() : mode.accepts();
        }
    }

    public record Route(List<Node> path, Direction from, Direction to, long limit) {}
    private record Step(Node node, Step previous, Direction from, int left, long limit) {
        boolean contains(Node candidate) {
            for (Step s = this; s != null; s = s.previous) if (s.node == candidate) return true;
            return false;
        }

        Route finish(Node target, Direction to) {
            var path = new ArrayList<Node>();
            path.add(target);
            for (Step s = this; s != null; s = s.previous) path.add(s.node);
            return new Route(List.copyOf(path.reversed()), from, to, limit);
        }
    }

    private final Map<UUID, Node> nodes = new HashMap<>();
    private final Map<Pos, Node> positions = new HashMap<>();

    public synchronized void add(Node node) {
        if (nodes.containsKey(node.id) || positions.containsKey(node.at))
            throw new IllegalArgumentException("Duplicate pipe node");
        nodes.put(node.id, node);
        positions.put(node.at, node);
    }

    public synchronized void remove(UUID id) {
        var old = nodes.remove(id);
        if (old != null) positions.remove(old.at);
    }

    public synchronized Node get(UUID id) { return nodes.get(id); }

    public synchronized boolean power(UUID id, boolean active) {
        var old = nodes.get(id);
        if (old == null || old.pipe == null || old.pipe.outlet() == null) return false;
        if (old.pipe.powered() != active) {
            remove(id);
            add(new Node(id, old.at, old.pipe.powered(active), null));
        }
        return true;
    }

    public synchronized boolean intact(Route route) {
        for (var node : route.path) if (nodes.get(node.id) != node) return false;
        return true;
    }

    /** Shortest powered path; only pumps reset the remaining pipe budget. */
    public synchronized Route find(UUID source, UUID destination) {
        Node start = nodes.get(source), end = nodes.get(destination);
        if (start == null || end == null || start == end || start.pipe != null || end.pipe != null
                || !start.at.world.equals(end.at.world)) return null;
        var queue = new ArrayDeque<Step>();
        var best = new HashMap<UUID, Integer>();
        queue.add(new Step(start, null, null, 0, Long.MAX_VALUE));
        while (!queue.isEmpty()) {
            var step = queue.remove();
            var current = step.node.pipe;
            for (var d : Direction.values()) {
                if (d == Direction.UNKNOWN) continue;
                if (current == null) {
                    if (!start.open(d, true)) continue;
                } else if (!current.openings().contains(d)
                        || current.outlet() != null && current.outlet() != d) continue;
                Node next = positions.get(step.node.at.next(d));
                if (next == null) continue;
                var entry = d.getOpposite();
                if (next == end && current != null && end.open(entry, false)) return step.finish(end, entry);
                Pipe pipe = next.pipe;
                if (pipe == null || !pipe.openings().contains(entry)) continue;
                int left = step.left - 1;
                long limit = step.limit;
                if (pipe.outlet() != null) {
                    if (!pipe.powered() || pipe.outlet() != d) continue;
                    left = pipe.range();
                    limit = Math.min(limit, pipe.limit());
                }
                if (left <= best.getOrDefault(next.id, -1) || step.contains(next)) continue;
                best.put(next.id, left);
                queue.add(new Step(next, step, current == null ? d : step.from, left, limit));
            }
        }
        return null;
    }
}
