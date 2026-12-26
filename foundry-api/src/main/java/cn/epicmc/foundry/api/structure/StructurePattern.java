package cn.epicmc.foundry.api.structure;

import cn.epicmc.foundry.api.capability.Direction;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;

/** Sparse block requirements relative to an anchor, authored facing north (+X right, -Z forward). */
public record StructurePattern(List<Cell> cells) {
    public StructurePattern {
        cells = List.copyOf(cells);
        if (cells.isEmpty()) throw new IllegalArgumentException("Empty structure");
        var positions = new HashSet<Offset>();
        for (var cell : cells) {
            if (!positions.add(cell.offset())) throw new IllegalArgumentException("Duplicate " + cell.offset());
        }
    }

    public record Offset(int x, int y, int z) {
        public Offset rotate(Direction facing) {
            return switch (facing) {
                case NORTH -> this;
                case EAST -> new Offset(Math.negateExact(z), y, x);
                case SOUTH -> new Offset(Math.negateExact(x), y, Math.negateExact(z));
                case WEST -> new Offset(z, y, Math.negateExact(x));
                default -> throw new IllegalArgumentException("Expected horizontal facing");
            };
        }
    }

    /** An empty definition means there is no loaded Foundry instance at this position. */
    public record Sample(Material material, Optional<NamespacedKey> definition) implements Reading {
        public Sample {
            Objects.requireNonNull(material);
            Objects.requireNonNull(definition);
        }
    }

    /** Custom predicates must be pure and safe to call concurrently across regions. */
    public record Cell(Offset offset, String label, Predicate<Sample> matches) {
        public Cell {
            Objects.requireNonNull(offset);
            Objects.requireNonNull(label);
            Objects.requireNonNull(matches);
        }

        /** Excludes registered Foundry instances even when their carrier matches. */
        public static Cell vanilla(int x, int y, int z, Material material) {
            return new Cell(new Offset(x, y, z), material.name(),
                sample -> sample.definition().isEmpty() && sample.material() == material);
        }

        public static Cell foundry(int x, int y, int z, NamespacedKey id) {
            return new Cell(new Offset(x, y, z), id.toString(), sample -> sample.definition().filter(id::equals).isPresent());
        }
    }

    public enum Status { MATCH, MISMATCH, NOT_OWNED, UNLOADED, OUT_OF_BOUNDS, STALE_INSTANCE }

    /** First failure in declaration order. The cell retains its original, unrotated offset. */
    public record Result(Status status, Optional<Cell> cell, Optional<Sample> actual) {
        public boolean matched() { return status == Status.MATCH; }
    }

    /** Return a sample or a reason why the position could not be read. */
    public interface Reader {
        Reading read(Offset rotated);
    }

    public sealed interface Reading permits Sample, Unavailable {}

    public record Unavailable(Status status) implements Reading {
        public Unavailable {
            Objects.requireNonNull(status);
            if (status == Status.MATCH || status == Status.MISMATCH) throw new IllegalArgumentException();
        }
    }

    /** Evaluate against a snapshot or region-local reader. Never reads past the first failure. */
    public Result evaluate(Direction facing, Reader reader) {
        for (var cell : cells) {
            Offset rotated;
            try {
                rotated = cell.offset().rotate(facing);
            } catch (ArithmeticException overflow) {
                return new Result(Status.OUT_OF_BOUNDS, Optional.of(cell), Optional.empty());
            }
            switch (reader.read(rotated)) {
                case Unavailable(var reason) -> {
                    return new Result(reason, Optional.of(cell), Optional.empty());
                }
                case Sample sample -> {
                    if (!cell.matches().test(sample))
                        return new Result(Status.MISMATCH, Optional.of(cell), Optional.of(sample));
                }
            }
        }
        return new Result(Status.MATCH, Optional.empty(), Optional.empty());
    }
}
