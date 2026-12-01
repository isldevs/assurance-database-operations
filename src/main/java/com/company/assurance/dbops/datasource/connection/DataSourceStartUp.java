package com.company.assurance.dbops.datasource.connection;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.stereotype.Component;

import com.zaxxer.hikari.HikariDataSource;

/**
 * Verifies mandatory metadata database connectivity during startup.
 *
 * <p>Operational database connections are managed independently and acquired on demand after
 * authorization and target approval.
 */
@Component
public class DataSourceStartUp implements SmartInitializingSingleton {

    private static final Logger log = LoggerFactory.getLogger(DataSourceStartUp.class);

    private static final int VALIDATION_TIMEOUT_SECONDS = 3;

    private static final String HEADER = "---------------- DATABASE CONNECTIONS ----------------";

    private static final String SEPARATOR = "-".repeat(HEADER.length());

    private static final String STARTUP_FAILURE_MESSAGE = "Mandatory metadata database is unavailable. Application startup aborted.";

    private final DataSource dataSource;

    public DataSourceStartUp(DataSource dataSource) {

        this.dataSource = dataSource;
    }

    @Override
    public void afterSingletonsInstantiated() {

        ConnectionStatus status = checkMetadataConnection();

        printReport(status);

        if (!status.connected()) {

            // Do not attach the original JDBC exception.
            // Driver messages may contain sensitive connection details.
            throw new IllegalStateException(STARTUP_FAILURE_MESSAGE);
        }
    }

    private ConnectionStatus checkMetadataConnection() {

        long startedAt = System.nanoTime();
        String engine = "UNKNOWN";

        try {

            engine = resolveConfiguredMetadataEngine();

            try (Connection connection = dataSource.getConnection()) {

                engine = resolveMetadataEngine(connection.getMetaData()
                        .getDatabaseProductName());

                boolean valid = connection.isValid(VALIDATION_TIMEOUT_SECONDS);

                return new ConnectionStatus(engine,
                                            valid,
                                            elapsedMillis(startedAt),
                                            valid
                                                    ? null
                                                    : "Connection validation failed",
                                            null,
                                            null);
            }

        } catch (SQLException ex) {

            return sqlFailure(engine, startedAt, ex);

        } catch (RuntimeException ex) {

            SQLException sqlException = findSqlException(ex);

            if (sqlException != null) {
                return sqlFailure(engine, startedAt, sqlException);
            }

            return new ConnectionStatus(engine,
                                        false,
                                        elapsedMillis(startedAt),
                                        "Unexpected datasource error",
                                        null,
                                        null);
        }
    }

    private static ConnectionStatus sqlFailure(String engine,
                                               long startedAt,
                                               SQLException ex) {

        return new ConnectionStatus(engine,
                                    false,
                                    elapsedMillis(startedAt),
                                    DataSourceErrorResolver.resolve(engine, ex),
                                    safeSqlState(ex.getSQLState()),
                                    ex.getErrorCode());
    }

    private static SQLException findSqlException(Throwable failure) {

        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());

        Throwable current = failure;

        while (current != null && visited.add(current)) {

            if (current instanceof SQLException sqlException) {
                return sqlException;
            }

            current = current.getCause();
        }

        return null;
    }

    private void printReport(ConnectionStatus status) {

        StringBuilder report = new StringBuilder();

        report.append("\n")
                .append(HEADER)
                .append("\n\n");

        report.append("  %-10s %-7s %-16s %7dms%n".formatted(status.engine(),
                                                             status.connected()
                                                                     ? "[UP]"
                                                                     : "[DOWN]",
                                                             "METADATA",
                                                             status.durationMs()));

        if (!status.connected()) {
            appendFailureDetails(report, status);
        }

        report.append("\n")
                .append("  Total: 1 | Connected: %d | Unavailable: %d".formatted(status.connected()
                        ? 1
                        : 0,
                                                                                 status.connected()
                                                                                         ? 0
                                                                                         : 1))
                .append("\n\n")
                .append("  Operational targets: ON_DEMAND")
                .append("\n\n")
                .append(SEPARATOR);

        if (status.connected()) {
            log.info("{}", report);
        } else {
            log.error("{}", report);
        }
    }

    private static void appendFailureDetails(StringBuilder report,
                                             ConnectionStatus status) {

        report.append("    Reason    : ")
                .append(status.reason())
                .append("\n");

        if (status.sqlState() != null) {

            report.append("    SQLState  : ")
                    .append(status.sqlState())
                    .append("\n");
        }

        if (status.errorCode() != null && status.errorCode() != 0) {

            report.append("    ErrorCode : ")
                    .append(status.errorCode())
                    .append("\n");
        }
    }

    private static String safeSqlState(String sqlState) {

        if (sqlState == null || !sqlState.matches("[A-Z0-9]{5}")) {
            return null;
        }

        return sqlState;
    }

    private static long elapsedMillis(long startedAt) {

        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt);
    }

    private static String resolveMetadataEngine(String productName) {

        if (productName == null || productName.isBlank()) {
            return "UNKNOWN";
        }

        return switch (productName.trim()
                .toUpperCase(Locale.ROOT)) {
            case "ORACLE" -> "ORACLE";
            case "POSTGRESQL" -> "POSTGRESQL";
            case "H2" -> "H2";
            default -> "UNKNOWN";
        };
    }

    private String resolveConfiguredMetadataEngine() {

        if (!(dataSource instanceof HikariDataSource hikariDataSource)) {
            return "UNKNOWN";
        }

        String jdbcUrl = hikariDataSource.getJdbcUrl();

        if (jdbcUrl == null || jdbcUrl.isBlank()) {
            return "UNKNOWN";
        }

        String normalizedUrl = jdbcUrl.toLowerCase(Locale.ROOT);

        if (normalizedUrl.startsWith("jdbc:oracle:")) {
            return "ORACLE";
        }

        if (normalizedUrl.startsWith("jdbc:postgresql:")) {
            return "POSTGRESQL";
        }

        if (normalizedUrl.startsWith("jdbc:h2:")) {
            return "H2";
        }

        return "UNKNOWN";
    }

    private record ConnectionStatus(String engine,
                                    boolean connected,
                                    long durationMs,
                                    String reason,
                                    String sqlState,
                                    Integer errorCode) {
    }
}
