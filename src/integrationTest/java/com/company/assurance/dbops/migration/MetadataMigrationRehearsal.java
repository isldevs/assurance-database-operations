package com.company.assurance.dbops.migration;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** Local PostgreSQL-to-Oracle metadata transfer. Rollback is the default; commit is explicit. */
public final class MetadataMigrationRehearsal {

    private static final String SOURCE_URL = "jdbc:postgresql://127.0.0.1:5433/dbops";
    private static final String TARGET_URL = "jdbc:oracle:thin:@//127.0.0.1:1523/freepdb1";
    private static final String TARGET_SCHEMA = "DBOPS_META_RH";
    private static final String TARGET_PROXY = "DBOPS_MIG_RH";

    private enum Mode {
        DRY_RUN, COMMIT, VERIFY_ONLY
    }

    private record Mapping(String project,
                           String dataSource,
                           String engine,
                           String environment,
                           boolean enabled) {
    }

    private static final Set<Mapping> APPROVED_MAPPINGS = Set.of(new Mapping("WING_CORE",
                                                                             "CORE_DB",
                                                                             "ORACLE",
                                                                             "STAGE",
                                                                             true),
                                                                 new Mapping("WING_CORE",
                                                                             "CORE_DB",
                                                                             "ORACLE",
                                                                             "STAGE2",
                                                                             true),
                                                                 new Mapping("WING_CORE",
                                                                             "CORE_DB",
                                                                             "ORACLE",
                                                                             "STAGE3",
                                                                             true),
                                                                 new Mapping("WING_CORE",
                                                                             "CORE_DB",
                                                                             "ORACLE",
                                                                             "UAT",
                                                                             true),
                                                                 new Mapping("WING_PAYMENT",
                                                                             "PAYMENT_DB",
                                                                             "POSTGRESQL",
                                                                             "STAGE3",
                                                                             true),
                                                                 new Mapping("WING_PERSONA",
                                                                             "PERSONA_DB",
                                                                             "ORACLE",
                                                                             "STAGE",
                                                                             true),
                                                                 new Mapping("WING_PERSONA",
                                                                             "PERSONA_DB",
                                                                             "ORACLE",
                                                                             "UAT",
                                                                             true));

    private enum Kind {
        TEXT, INTEGER, BOOLEAN, TIMESTAMP
    }

    private record Column(String name,
                          Kind kind) {
    }

    private record Table(String name,
                         int expected,
                         List<Column> columns) {
        String projection() {
            return String.join(", ",
                               columns.stream()
                                       .map(Column::name)
                                       .toList());
        }
    }

    private static final List<Table> TABLES = List.of(table("db_environment", 4, "code name description sort_order:i is_production:b enabled:b"),
                                                      table("db_project",
                                                            3,
                                                            "id project_code project_name owner_name status promotion_mode created_by created_at:t updated_at:t row_version:i"),
                                                      table("db_data_source",
                                                            3,
                                                            "id data_source data_source_name engine description enabled:b created_by created_at:t updated_at:t row_version:i"),
                                                      table("db_project_member", 7, "id project_id user_id role_code enabled:b created_by created_at:t"),
                                                      table("db_project_environment",
                                                            7,
                                                            "id project_id environment_code enabled:b promotion_order:i approval_policy_ref created_at:t updated_at:t row_version:i"),
                                                      table("db_project_env_datasource",
                                                            7,
                                                            "id project_environment_id data_source_id schema_name jdbc_url secret_ref enabled:b connection_timeout_ms:i validation_timeout_ms:i created_at:t updated_at:t row_version:i"));

    private static final Set<String> EMPTY_TABLES = Set.of("db_activity",
                                                           "db_activity_approval",
                                                           "db_activity_env",
                                                           "db_activity_env_source",
                                                           "db_activity_env_source_dependency",
                                                           "db_activity_script_package_assignment",
                                                           "db_activity_template",
                                                           "db_activity_template_version",
                                                           "db_activity_type",
                                                           "db_audit_event",
                                                           "db_backup",
                                                           "db_environment_execution",
                                                           "db_execution",
                                                           "db_execution_event",
                                                           "db_execution_parameter",
                                                           "db_execution_step",
                                                           "db_recovery",
                                                           "db_recovery_approval",
                                                           "db_recovery_target",
                                                           "db_script",
                                                           "db_script_dependency",
                                                           "db_script_package",
                                                           "db_script_package_version",
                                                           "db_script_parameter",
                                                           "db_sub_activity_type",
                                                           "db_target_execution");

    private MetadataMigrationRehearsal() {
    }

    public static void main(String[] args) {
        try {
            Mode mode = switch (args.length) {
                case 0 -> Mode.DRY_RUN;
                case 1 -> switch (args[0]) {
                    case "--commit" -> Mode.COMMIT;
                    case "--verify-only" -> Mode.VERIFY_ONLY;
                    default -> throw new IllegalStateException("Unsupported argument");
                };
                default -> throw new IllegalStateException("Specify at most one argument");
            };
            run(mode);
        } catch (SQLException ex) {
            // Never print raw driver messages, which may contain confidential values.
            System.err.printf("MIGRATION FAILED: SQLState=%s, vendorCode=%d%n", ex.getSQLState(), ex.getErrorCode());
            System.exit(1);
        } catch (IllegalStateException ex) {
            System.err.println("MIGRATION FAILED: " + ex.getMessage());
            System.exit(1);
        }
    }

    private static void run(Mode mode) throws SQLException {
        String sourcePassword = requireEnv("DBOPS_REHEARSAL_SOURCE_PASSWORD");
        String targetPassword = requireEnv("DBOPS_REHEARSAL_MIGRATION_PASSWORD");
        String approvedHash = mode == Mode.COMMIT
                ? requireEnv("DBOPS_REHEARSAL_APPROVED_SNAPSHOT_SHA256")
                : null;
        if (mode == Mode.COMMIT) {
            require(approvedHash.matches("[0-9a-fA-F]{64}"), "Invalid approved snapshot checksum");
        }
        DriverManager.setLoginTimeout(15);
        System.out.println("Migration mode: " + mode);
        try (Connection source = DriverManager.getConnection(SOURCE_URL, "dbops", sourcePassword); Connection target = openTarget(targetPassword)) {
            source.setReadOnly(true);
            source.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            source.setAutoCommit(false);
            target.setAutoCommit(false);
            try {
                if (mode == Mode.VERIFY_ONLY)
                    beginReadOnly(target);
                verifyIdentity(source, target);
                verifyTableSet(source, target);
                if (mode != Mode.VERIFY_ONLY)
                    lockTargetTables(target);
                verifyEmptyTables(source, "public.");
                verifyEmptyTables(target, TARGET_SCHEMA + ".");

                Map<String, Map<String, List<Object>>> snapshot = new LinkedHashMap<>();
                for (Table table : TABLES) {
                    Map<String, List<Object>> rows = read(source, "public.", table);
                    require(rows.size() == table.expected(), "Unexpected source count: " + table.name());
                    snapshot.put(table.name(), rows);
                    if (mode != Mode.VERIFY_ONLY) {
                        Map<String, List<Object>> destination = read(target, TARGET_SCHEMA + ".", table);
                        if (table.name()
                                .equals("db_environment")) {
                            require(rows.equals(destination), "Environment seed mismatch");
                        } else {
                            require(destination.isEmpty(), "Destination is not empty: " + table.name());
                        }
                    }
                }
                verifySourceMappings(source);
                String snapshotHash = snapshotHash(snapshot);
                System.out.println("SOURCE_SNAPSHOT_SHA256: " + snapshotHash);

                if (mode == Mode.VERIFY_ONLY) {
                    reconcile(target, snapshot);
                    System.out.println("METADATA MIGRATION VERIFY ONLY: PASS");
                    return;
                }
                if (mode == Mode.COMMIT) {
                    require(snapshotHash.equalsIgnoreCase(approvedHash), "Source snapshot differs from approved dry run");
                }
                System.out.println("Source inventory and environment seeds: PASS");
                int inserted = 0;
                for (Table table : TABLES) {
                    if (table.name()
                            .equals("db_environment"))
                        continue;
                    System.out.println("Inserting " + table.name());
                    inserted += insert(target, table, snapshot.get(table.name()));
                }
                require(inserted == 27, "Unexpected inserted row count");
                reconcile(target, snapshot);

                if (mode == Mode.COMMIT) {
                    System.out.println("Approved snapshot and pre-commit reconciliation: PASS");
                    try {
                        target.commit();
                    } catch (SQLException ex) {
                        System.err.println("COMMIT OUTCOME UNKNOWN: do not retry; use verify-only and inspect destination.");
                        throw ex;
                    }
                    System.out.println("Oracle commit acknowledged: PASS");
                    try (Connection verification = openTarget(targetPassword)) {
                        verification.setAutoCommit(false);
                        try {
                            beginReadOnly(verification);
                            verifyIdentity(source, verification);
                            verifyTableSet(source, verification);
                            reconcile(verification, snapshot);
                        } finally {
                            verification.rollback();
                        }
                    } catch (SQLException | RuntimeException ex) {
                        System.err.println("COMMIT ACKNOWLEDGED; post-commit verification failed. Do not retry the transfer.");
                        throw ex;
                    }
                    System.out.println("Independent post-commit reconciliation: PASS");
                    System.out.println("METADATA MIGRATION COMMIT: PASS");
                } else {
                    target.rollback();
                    System.out.println("Oracle transaction rolled back: PASS");
                    beginReadOnly(target);
                    for (Table table : TABLES) {
                        Map<String, List<Object>> rows = read(target, TARGET_SCHEMA + ".", table);
                        require(table.name()
                                .equals("db_environment")
                                        ? rows.equals(snapshot.get(table.name()))
                                        : rows.isEmpty(), "Post-rollback destination mismatch: " + table.name());
                    }
                    verifyEmptyTables(target, TARGET_SCHEMA + ".");
                    System.out.println("Post-rollback destination inventory: PASS (4 seeds, 31 empty tables)");
                    System.out.println("METADATA MIGRATION DRY RUN: PASS");
                }
            } finally {
                try {
                    target.rollback();
                } finally {
                    source.rollback();
                }
            }
        }
    }

    private static Connection openTarget(String password) throws SQLException {
        return DriverManager.getConnection(TARGET_URL, TARGET_PROXY + "[" + TARGET_SCHEMA + "]", password);
    }

    private static void beginReadOnly(Connection connection) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.execute("SET TRANSACTION READ ONLY");
        }
    }

    private static void reconcile(Connection target,
                                  Map<String, Map<String, List<Object>>> snapshot) throws SQLException {
        for (Table table : TABLES) {
            require(snapshot.get(table.name())
                    .equals(read(target, TARGET_SCHEMA + ".", table)), "Row reconciliation failed: " + table.name());
            System.out.printf("[PASS] %s: %d rows%n", table.name(), table.expected());
        }
        verifyEmptyTables(target, TARGET_SCHEMA + ".");
        System.out.println("Row reconciliation: PASS (31 records, 32 tables)");
    }

    private static String snapshotHash(Map<String, Map<String, List<Object>>> snapshot) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            hashField(digest, "DBOPS_METADATA_V1");
            for (String name : expectedTables()) {
                hashField(digest, name);
                var rows = snapshot.getOrDefault(name, Map.of());
                hashField(digest, Integer.toString(rows.size()));
                for (String key : new TreeSet<>(rows.keySet())) {
                    hashField(digest, key);
                    var values = rows.get(key);
                    hashField(digest, Integer.toString(values.size()));
                    for (Object value : values) {
                        hashField(digest,
                                  value == null
                                          ? null
                                          : value.toString());
                    }
                }
            }
            return HexFormat.of()
                    .formatHex(digest.digest());
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is unavailable");
        }
    }

    private static void hashField(MessageDigest digest,
                                  String value) {
        if (value == null) {
            digest.update(ByteBuffer.allocate(4)
                    .putInt(-1)
                    .array());
            return;
        }
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        digest.update(ByteBuffer.allocate(4)
                .putInt(bytes.length)
                .array());
        digest.update(bytes);
    }

    private static void verifyIdentity(Connection source,
                                       Connection target) throws SQLException {
        try (var statement = source.createStatement(); var rs = statement.executeQuery(
                                                                                       "SELECT current_database(), current_user, current_schema(), current_setting('transaction_read_only'), current_setting('transaction_isolation')")) {
            require(rs.next() && "dbops".equals(rs.getString(1)) && "dbops".equals(rs.getString(2)) && "public".equals(rs.getString(3)) && "on".equals(rs
                    .getString(4)) && "repeatable read".equals(rs.getString(5)), "Unexpected PostgreSQL source identity");
        }
        try (var statement = target.createStatement(); var rs = statement.executeQuery(
                                                                                       """
                                                                                       SELECT SYS_CONTEXT('USERENV','SESSION_USER'), SYS_CONTEXT('USERENV','CURRENT_SCHEMA'),
                                                                                              SYS_CONTEXT('USERENV','PROXY_USER'), SYS_CONTEXT('USERENV','CON_NAME') FROM dual
                                                                                       """)) {
            require(rs.next() && TARGET_SCHEMA.equals(rs.getString(1)) && TARGET_SCHEMA.equals(rs.getString(2)) && TARGET_PROXY.equals(rs.getString(
                                                                                                                                                    3)) && "FREEPDB1"
                                                                                                                                                            .equals(rs
                                                                                                                                                                    .getString(4)),
                    "Unexpected Oracle destination identity");
        }
        System.out.println("Source and destination identities: PASS");
    }

    private static Set<String> expectedTables() {
        Set<String> names = new TreeSet<>(EMPTY_TABLES);
        TABLES.forEach(table -> names.add(table.name()));
        return names;
    }

    private static void verifyTableSet(Connection source,
                                       Connection target) throws SQLException {
        Set<String> expected = expectedTables();
        require(expected.size() == 32, "Invalid table allowlist");
        require(expected.equals(tableNames(source, """
                                                   SELECT table_name FROM information_schema.tables
                                                   WHERE table_schema = 'public' AND table_type = 'BASE TABLE' AND left(table_name,3) = 'db_'
                                                   """)), "Unexpected PostgreSQL table set");
        require(expected.equals(tableNames(target, "SELECT LOWER(table_name) FROM user_tables WHERE SUBSTR(table_name,1,3) = 'DB_'")),
                "Unexpected Oracle table set");
    }

    private static Set<String> tableNames(Connection connection,
                                          String sql) throws SQLException {
        Set<String> names = new TreeSet<>();
        try (var statement = connection.createStatement(); var rs = statement.executeQuery(sql)) {
            while (rs.next())
                names.add(rs.getString(1));
        }
        return names;
    }

    private static void lockTargetTables(Connection target) throws SQLException {
        try (var statement = target.createStatement()) {
            for (String table : expectedTables()) {
                statement.execute("LOCK TABLE " + TARGET_SCHEMA + "." + table + " IN EXCLUSIVE MODE NOWAIT");
            }
        }
    }

    private static void verifyEmptyTables(Connection connection,
                                          String schema) throws SQLException {
        for (String table : EMPTY_TABLES) {
            require(count(connection, schema + table) == 0, "Unexpected data in " + schema + table);
        }
    }

    private static long count(Connection connection,
                              String table) throws SQLException {
        try (var statement = connection.createStatement(); var rs = statement.executeQuery("SELECT COUNT(*) FROM " + table)) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private static Map<String, List<Object>> read(Connection connection,
                                                  String schema,
                                                  Table table) throws SQLException {
        Map<String, List<Object>> rows = new LinkedHashMap<>();
        try (var statement = connection.createStatement(); var rs = statement.executeQuery("SELECT " + table.projection() + " FROM " + schema + table.name())) {
            while (rs.next()) {
                List<Object> row = new ArrayList<>();
                for (int i = 0; i < table.columns()
                        .size(); i++) {
                    int index = i + 1;
                    Object value = switch (table.columns()
                            .get(i)
                            .kind()) {
                        case TEXT -> rs.getString(index);
                        case INTEGER -> rs.getInt(index);
                        case BOOLEAN -> rs.getBoolean(index);
                        case TIMESTAMP -> {
                            OffsetDateTime timestamp = rs.getObject(index, OffsetDateTime.class);
                            yield timestamp == null
                                    ? null
                                    : timestamp.toInstant();
                        }
                    };
                    row.add(rs.wasNull()
                            ? null
                            : value);
                }
                String key = (String) row.getFirst();
                require(key != null && rows.putIfAbsent(key, row) == null, "Invalid primary key: " + table.name());
            }
        }
        return rows;
    }

    private static int insert(Connection target,
                              Table table,
                              Map<String, List<Object>> rows) throws SQLException {
        String placeholders = String.join(", ",
                                          java.util.Collections.nCopies(table.columns()
                                                  .size(), "?"));
        String sql = "INSERT INTO " + TARGET_SCHEMA + "." + table.name() + " (" + table.projection() + ") VALUES (" + placeholders + ")";
        int inserted = 0;
        try (PreparedStatement statement = target.prepareStatement(sql)) {
            for (List<Object> row : rows.values()) {
                for (int i = 0; i < row.size(); i++) {
                    bind(statement,
                         i + 1,
                         table.columns()
                                 .get(i)
                                 .kind(),
                         row.get(i));
                }
                int affected = statement.executeUpdate();
                require(affected == 1, "Unexpected insert count: " + table.name());
                inserted += affected;
            }
        }
        return inserted;
    }

    private static void bind(PreparedStatement statement,
                             int index,
                             Kind kind,
                             Object value) throws SQLException {
        if (value == null) {
            statement.setNull(index, switch (kind) {
                case TEXT -> Types.VARCHAR;
                case INTEGER -> Types.NUMERIC;
                case BOOLEAN -> Types.BOOLEAN;
                case TIMESTAMP -> Types.TIMESTAMP_WITH_TIMEZONE;
            });
            return;
        }
        switch (kind) {
            case TEXT -> {
                require(!((String) value).isEmpty(), "Empty string cannot be preserved in Oracle VARCHAR2");
                statement.setString(index, (String) value);
            }
            case INTEGER -> statement.setInt(index, (Integer) value);
            case BOOLEAN -> statement.setBoolean(index, (Boolean) value);
            case TIMESTAMP -> statement.setObject(index, ((Instant) value).atOffset(ZoneOffset.UTC), Types.TIMESTAMP_WITH_TIMEZONE);
        }
    }

    private static void verifySourceMappings(Connection source) throws SQLException {
        try (var statement = source.createStatement(); var rs = statement.executeQuery(
                                                                                       """
                                                                                       SELECT p.project_code, ds.data_source, ds.engine, pe.environment_code, ped.enabled
                                                                                       FROM public.db_project_env_datasource ped
                                                                                       JOIN public.db_project_environment pe ON pe.id = ped.project_environment_id
                                                                                       JOIN public.db_project p ON p.id = pe.project_id
                                                                                       JOIN public.db_data_source ds ON ds.id = ped.data_source_id
                                                                                       ORDER BY p.project_code, ds.data_source, pe.environment_code
                                                                                       """)) {
            Set<Mapping> mappings = new java.util.HashSet<>();
            while (rs.next()) {
                var mapping = new Mapping(rs.getString(1),
                                          rs.getString(2),
                                          rs.getString(3),
                                          rs.getString(4),
                                          rs.getBoolean(5));
                require(!rs.wasNull(), "Null mapping enabled flag");
                require(mappings.add(mapping), "Duplicate operational mapping");
                System.out.printf("Mapping: %s / %s / %s / %s / enabled=%s%n",
                                  mapping.project(),
                                  mapping.dataSource(),
                                  mapping.engine(),
                                  mapping.environment(),
                                  mapping.enabled());
            }
            require(mappings.equals(APPROVED_MAPPINGS), "Source operational mappings differ from approved inventory");
            System.out.println("Exact operational mapping allowlist: PASS");
        }
        try (var statement = source.createStatement(); var rs = statement.executeQuery("""
                                                                                       SELECT COUNT(*) FROM public.db_project p WHERE NOT EXISTS (
                                                                                           SELECT 1 FROM public.db_project_member pm WHERE pm.project_id = p.id
                                                                                           AND pm.enabled = TRUE AND pm.role_code = 'PROJECT_ADMIN')
                                                                                       """)) {
            rs.next();
            require(rs.getLong(1) == 0, "Source project without an active administrator");
        }
    }

    private static Table table(String name,
                               int expected,
                               String definitions) {
        List<Column> columns = new ArrayList<>();
        for (String definition : definitions.split(" ")) {
            String[] parts = definition.split(":");
            Kind kind = parts.length == 1
                    ? Kind.TEXT
                    : switch (parts[1]) {
                        case "i" -> Kind.INTEGER;
                        case "b" -> Kind.BOOLEAN;
                        case "t" -> Kind.TIMESTAMP;
                        default -> throw new IllegalArgumentException("Unknown column type");
                    };
            columns.add(new Column(parts[0],
                                   kind));
        }
        return new Table(name,
                         expected,
                         List.copyOf(columns));
    }

    private static String requireEnv(String name) {
        String value = System.getenv(name);
        require(value != null && !value.isBlank(), "Missing environment variable: " + name);
        return value;
    }

    private static void require(boolean condition,
                                String message) {
        if (!condition)
            throw new IllegalStateException(message);
    }
}
