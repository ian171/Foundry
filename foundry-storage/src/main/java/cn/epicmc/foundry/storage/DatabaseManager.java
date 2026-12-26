package cn.epicmc.foundry.storage;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.logging.Level;
import java.util.logging.Logger;

/** Chunk index and write-behind store. Only immutable values cross the JDBC boundary. */
public final class DatabaseManager implements AutoCloseable {
    public record ChunkKey(UUID world, int x, int z) {}
    public record Position(UUID world, int x, int y, int z) {
        public ChunkKey chunk() { return new ChunkKey(world, x >> 4, z >> 4); }
    }
    public record Row(Position position, UUID id, String definition, String state, String payload) {
        public Row(Position position, UUID id, String definition, String state) {
            this(position, id, definition, state, "");
        }
    }

    private final Map<ChunkKey, Map<Position, Row>> index = new HashMap<>();
    private final Map<Position, Optional<Row>> pending = new HashMap<>();
    private final Map<UUID, String> transfers = new HashMap<>();
    private final Map<UUID, Optional<String>> changes = new HashMap<>();
    private final Connection connection;
    private final ScheduledExecutorService writer = Executors.newSingleThreadScheduledExecutor(
        Thread.ofPlatform().daemon().name("Foundry-SQLite").factory());

    public DatabaseManager(Path file, Logger logger) throws IOException, SQLException {
        Files.createDirectories(file.toAbsolutePath().getParent());
        // Direct driver reference also works in an isolated plugin classloader.
        connection = new org.sqlite.JDBC().connect("jdbc:sqlite:" + file.toAbsolutePath(), new Properties());
        try (Statement sql = connection.createStatement()) {
            sql.execute("""
                CREATE TABLE IF NOT EXISTS blocks_v1 (
                  world TEXT NOT NULL, x INTEGER, y INTEGER, z INTEGER,
                  id TEXT NOT NULL, definition TEXT NOT NULL, state TEXT NOT NULL,
                  PRIMARY KEY(world,x,y,z))
                """);
            // Upgrade pre-machine databases without rewriting existing block identities.
            boolean hasPayload = false;
            try (ResultSet columns = sql.executeQuery("PRAGMA table_info(blocks_v1)")) {
                while (columns.next()) hasPayload |= "payload".equals(columns.getString("name"));
            }
            if (!hasPayload) sql.execute("ALTER TABLE blocks_v1 ADD COLUMN payload TEXT NOT NULL DEFAULT ''");
            try (ResultSet rs = sql.executeQuery("SELECT world,x,y,z,id,definition,state,payload FROM blocks_v1")) {
                while (rs.next()) {
                    Position p = new Position(UUID.fromString(rs.getString(1)), rs.getInt(2),
                        rs.getInt(3), rs.getInt(4));
                    index.computeIfAbsent(p.chunk(), k -> new HashMap<>()).put(p,
                        new Row(p, UUID.fromString(rs.getString(5)), rs.getString(6), rs.getString(7), rs.getString(8)));
                }
            }
            sql.execute("CREATE TABLE IF NOT EXISTS transfers_v1 (id TEXT PRIMARY KEY, payload TEXT NOT NULL)");
            try (ResultSet rs = sql.executeQuery("SELECT id,payload FROM transfers_v1")) {
                while (rs.next()) transfers.put(UUID.fromString(rs.getString(1)), rs.getString(2));
            }
            connection.setAutoCommit(false);
        } catch (SQLException | RuntimeException e) {
            connection.close();
            throw e;
        }
        writer.scheduleWithFixedDelay(() -> {
            try {
                flush();
            } catch (SQLException e) {
                logger.log(Level.SEVERE, "Block save failed, retrying next batch", e);
            }
        }, 1, 1, TimeUnit.SECONDS);
    }

    public synchronized Set<ChunkKey> chunks() {
        return Set.copyOf(index.keySet());
    }

    public synchronized List<Row> rows(UUID world, int x, int z) {
        return List.copyOf(index.getOrDefault(new ChunkKey(world, x, z), Map.of()).values());
    }

    public synchronized void put(Row row) {
        Position p = row.position();
        Row previous = index.computeIfAbsent(p.chunk(), k -> new HashMap<>()).put(p, row);
        if (!row.equals(previous)) pending.put(p, Optional.of(row));
    }

    public synchronized void delete(Position p) {
        Map<Position, Row> chunk = index.get(p.chunk());
        if (chunk == null || chunk.remove(p) == null) return;
        if (chunk.isEmpty()) index.remove(p.chunk());
        pending.put(p, Optional.empty());
    }

    // Never hold the index lock during disk I/O. A newer change wins on retry.
    public synchronized Map<UUID, String> transfers() { return Map.copyOf(transfers); }

    /** Publish both sides of one regional mutation to the same SQLite batch. */
    public synchronized void settle(Row machine, UUID request, String outstanding) {
        put(machine);
        if (outstanding == null) transfers.remove(request);
        else transfers.put(request, outstanding);
        changes.put(request, Optional.ofNullable(outstanding));
    }

    void flush() throws SQLException {
        synchronized (connection) {
            Map<UUID, Optional<String>> ledger;
            Map<Position, Optional<Row>> batch;
            synchronized (this) {
                if (pending.isEmpty() && changes.isEmpty()) return;
                ledger = new HashMap<>(changes);
                changes.clear();
                batch = new HashMap<>(pending);
                pending.clear();
            }
            try (PreparedStatement save = connection.prepareStatement(
                     "INSERT OR REPLACE INTO blocks_v1(world,x,y,z,id,definition,state,payload) VALUES(?,?,?,?,?,?,?,?)");
                 PreparedStatement remove = connection.prepareStatement(
                     "DELETE FROM blocks_v1 WHERE world=? AND x=? AND y=? AND z=?")) {
                for (var entry : batch.entrySet()) {
                    Position p = entry.getKey();
                    Row row = entry.getValue().orElse(null);
                    PreparedStatement stmt = row == null ? remove : save;
                    stmt.setString(1, p.world().toString());
                    stmt.setInt(2, p.x());
                    stmt.setInt(3, p.y());
                    stmt.setInt(4, p.z());
                    if (row != null) {
                        stmt.setString(5, row.id().toString());
                        stmt.setString(6, row.definition());
                        stmt.setString(7, row.state());
                        stmt.setString(8, row.payload());
                    }
                    stmt.addBatch();
                }
                save.executeBatch();
                remove.executeBatch();
                if (!ledger.isEmpty()) {
                    try (var upsert = connection.prepareStatement("INSERT OR REPLACE INTO transfers_v1 VALUES(?,?)");
                         var delete = connection.prepareStatement("DELETE FROM transfers_v1 WHERE id=?")) {
                        for (var entry : ledger.entrySet()) {
                            String payload = entry.getValue().orElse(null);
                            var statement = payload == null ? delete : upsert;
                            statement.setString(1, entry.getKey().toString());
                            if (payload != null) statement.setString(2, payload);
                            statement.addBatch();
                        }
                        upsert.executeBatch();
                        delete.executeBatch();
                    }
                }
                connection.commit();
            } catch (SQLException e) {
                synchronized (this) {
                    ledger.forEach(changes::putIfAbsent);
                    batch.forEach(pending::putIfAbsent);
                }
                connection.rollback();
                throw e;
            }
        }
    }

    @Override
    public void close() throws SQLException {
        writer.close();
        try (connection) {
            flush();
        }
    }
}
