package com.company.assurance.dbops.datasource.connection;

import java.sql.SQLException;
import java.util.Arrays;
import java.util.Properties;

import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.stereotype.Component;

import com.company.assurance.dbops.datasource.DataSourceKey;
import com.company.assurance.dbops.datasource.engine.DatabaseEngine;
import com.company.assurance.dbops.datasource.validation.OperationalDataSourcePolicyValidator;

@Component
public class DataSourceConnectionTester {

    private static final int VALIDATION_TIMEOUT_SECONDS = 3;

    private final OperationalDataSourcePolicyValidator operationalDataSourcePolicyValidator;

    public DataSourceConnectionTester(OperationalDataSourcePolicyValidator operationalDataSourcePolicyValidator) {

        this.operationalDataSourcePolicyValidator = operationalDataSourcePolicyValidator;
    }

    public boolean test(DataSourceKey key,
                        DatabaseEngine engine,
                        String jdbcUrl,
                        String username,
                        char[] password) {

        try {

            operationalDataSourcePolicyValidator.requireAllowed(key, engine, jdbcUrl);

            DriverManagerDataSource target = createDataSource(engine, jdbcUrl, username, password);

            try (var connection = target.getConnection()) {

                return connection.isValid(VALIDATION_TIMEOUT_SECONDS);

            } catch (SQLException exception) {

                throw new CannotGetJdbcConnectionException("Operational database connection test failed",
                                                           exception);
            }

        } finally {

            if (password != null) {
                Arrays.fill(password, '\0');
            }
        }
    }

    DriverManagerDataSource createDataSource(DatabaseEngine engine,
                                             String jdbcUrl,
                                             String username,
                                             char[] password) {

        DriverManagerDataSource target = new DriverManagerDataSource();

        target.setDriverClassName(driverClassName(engine));
        target.setUrl(jdbcUrl);
        target.setUsername(username);

        Properties properties = new Properties();

        properties.setProperty("password", new String(password));

        configureDriverTimeouts(properties, engine);

        target.setConnectionProperties(properties);

        return target;
    }

    private static String driverClassName(DatabaseEngine engine) {

        return switch (engine) {
            case ORACLE -> "oracle.jdbc.OracleDriver";

            case POSTGRESQL -> "org.postgresql.Driver";
        };
    }

    private static void configureDriverTimeouts(Properties properties,
                                                DatabaseEngine engine) {

        switch (engine) {
            case ORACLE -> {
                properties.setProperty("oracle.net.CONNECT_TIMEOUT", "3000");

                properties.setProperty("oracle.jdbc.ReadTimeout", "5000");
            }

            case POSTGRESQL -> {
                properties.setProperty("connectTimeout", "3");

                properties.setProperty("socketTimeout", "5");

                properties.setProperty("tcpKeepAlive", "true");
            }
        }
    }
}
