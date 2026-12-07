package tn.fss.ferforge.server.offsite;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

/**
 * The off-site copy in PostgreSQL (Neon in production). Two tables keyed by the event name, so
 * events can share a database. A connection is opened per call and closed after it, so Neon can
 * scale to zero when nothing changes. Every statement takes its values as parameters.
 */
public final class JdbcOffsiteStore implements OffsiteStore {

    private static final String SCHEMA = """
            create table if not exists ferforge_record (
              event text not null, position bigint not null, hash char(64) not null, line text not null,
              primary key (event, position));
            create table if not exists ferforge_comments (
              event text not null, score_id text not null, line text not null,
              primary key (event, score_id));
            """;

    private final String jdbcUrl;
    private final Properties properties;
    private final String event;
    private boolean schemaReady;

    /** Neon: checked TLS, the password only in the driver's properties (OffsiteConfig). */
    public JdbcOffsiteStore(OffsiteConfig config) {
        this(config.jdbcUrl(), config.properties(), config.event());
    }

    /** Any address; tests use a local PostgreSQL without TLS. */
    JdbcOffsiteStore(String jdbcUrl, Properties properties, String event) {
        this.jdbcUrl = jdbcUrl;
        this.properties = properties;
        this.event = event;
    }

    private Connection connect() throws SQLException {
        Connection connection = DriverManager.getConnection(jdbcUrl, properties);
        if (!schemaReady) {
            try (Statement s = connection.createStatement()) {
                s.execute(SCHEMA);
            }
            schemaReady = true;
        }
        return connection;
    }

    @Override
    public synchronized long nextPosition() throws SQLException {
        try (Connection c = connect();
             PreparedStatement s = c.prepareStatement("select coalesce(max(position) + 1, 0) from ferforge_record where event = ?")) {
            s.setString(1, event);
            try (ResultSet r = s.executeQuery()) {
                r.next();
                return r.getLong(1);
            }
        }
    }

    @Override
    public synchronized void write(List<RecordLine> records, List<CommentLine> comments) throws Exception {
        try (Connection c = connect()) {
            c.setAutoCommit(false);
            try {
                try (PreparedStatement s = c.prepareStatement(
                        "insert into ferforge_record (event, position, hash, line) values (?, ?, ?, ?) on conflict do nothing")) {
                    for (RecordLine r : records) {
                        s.setString(1, event);
                        s.setLong(2, r.position());
                        s.setString(3, r.hash());
                        s.setString(4, r.line());
                        s.addBatch();
                    }
                    s.executeBatch();
                }
                if (!records.isEmpty()) {
                    Map<Long, String> stored = new HashMap<>();
                    try (PreparedStatement s = c.prepareStatement(
                            "select position, hash from ferforge_record where event = ? and position between ? and ?")) {
                        s.setString(1, event);
                        s.setLong(2, records.get(0).position());
                        s.setLong(3, records.get(records.size() - 1).position());
                        try (ResultSet r = s.executeQuery()) {
                            while (r.next()) {
                                stored.put(r.getLong(1), r.getString(2));
                            }
                        }
                    }
                    for (RecordLine r : records) {
                        if (!r.hash().equals(stored.get(r.position()))) {
                            throw new OffsiteMismatch("record " + r.position() + " differs in the copy");
                        }
                    }
                }
                try (PreparedStatement insert = c.prepareStatement(
                        "insert into ferforge_comments (event, score_id, line) values (?, ?, ?) on conflict do nothing");
                     PreparedStatement read = c.prepareStatement("select line from ferforge_comments where event = ? and score_id = ?")) {
                    for (CommentLine w : comments) {
                        insert.setString(1, event);
                        insert.setString(2, w.scoreId());
                        insert.setString(3, w.line());
                        insert.executeUpdate();
                        read.setString(1, event);
                        read.setString(2, w.scoreId());
                        try (ResultSet r = read.executeQuery()) {
                            if (!r.next() || !w.line().equals(r.getString(1))) {
                                throw new OffsiteMismatch("the words of " + w.scoreId() + " differ in the copy");
                            }
                        }
                    }
                }
                c.commit();
            } catch (Exception e) {
                c.rollback();
                throw e;
            }
        }
    }

    @Override
    public synchronized List<String> recordLines() throws SQLException {
        return lines("select line from ferforge_record where event = ? order by position");
    }

    @Override
    public synchronized List<String> commentLines() throws SQLException {
        return lines("select line from ferforge_comments where event = ? order by score_id");
    }

    @Override
    public synchronized List<CommentLine> commentRows() throws SQLException {
        List<CommentLine> rows = new ArrayList<>();
        try (Connection c = connect();
             PreparedStatement s = c.prepareStatement("select score_id, line from ferforge_comments where event = ? order by score_id")) {
            s.setString(1, event);
            try (ResultSet r = s.executeQuery()) {
                while (r.next()) {
                    rows.add(new CommentLine(r.getString(1), r.getString(2)));
                }
            }
        }
        return rows;
    }

    private List<String> lines(String query) throws SQLException {
        List<String> lines = new ArrayList<>();
        try (Connection c = connect(); PreparedStatement s = c.prepareStatement(query)) {
            s.setString(1, event);
            try (ResultSet r = s.executeQuery()) {
                while (r.next()) {
                    lines.add(r.getString(1));
                }
            }
        }
        return lines;
    }
}
