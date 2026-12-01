package com.company.assurance.dbops.datasource;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

import com.zaxxer.hikari.HikariDataSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnabledIfEnvironmentVariable(named = "DBOPS_METADATA_REHEARSAL", matches = "true")
public class OracleMetadataConnectivityRehearsalTests {

    @Test
    void shouldConnectToOracleMetadataUsingRuntimeAccount() throws Exception {

        try (ConfigurableApplicationContext context = new SpringApplicationBuilder(MetadataConfiguration.class).profiles("dev")
                .web(WebApplicationType.NONE)
                .run()) {

            assertFalse(context.getEnvironment()
                    .getRequiredProperty("spring.flyway.enabled", Boolean.class));

            HikariDataSource dataSource = context.getBean(HikariDataSource.class);

            assertEquals("dbops-metadata", dataSource.getPoolName());

            try (Connection first = dataSource.getConnection(); Connection second = dataSource.getConnection()) {

                verifyConnection(first);
                verifyConnection(second);
            }

            // Verify schema resolution after returning a connection
            // to the pool and borrowing it again.
            try (Connection reused = dataSource.getConnection()) {
                verifyConnection(reused);
            }
        }

        System.out.println("Oracle metadata connectivity rehearsal: PASS");
    }

    private static void verifyConnection(Connection connection) throws Exception {

        assertEquals("Oracle",
                     connection.getMetaData()
                             .getDatabaseProductName());

        assertTrue(connection.isValid(3));

        try (Statement statement = connection.createStatement(); ResultSet result = statement.executeQuery("""
                                                                                                           SELECT SYS_CONTEXT('USERENV', 'SESSION_USER'),
                                                                                                                  SYS_CONTEXT('USERENV', 'CURRENT_SCHEMA'),
                                                                                                                  SYS_CONTEXT('USERENV', 'PROXY_USER'),
                                                                                                                  SYS_CONTEXT('USERENV', 'CON_NAME')
                                                                                                           FROM dual
                                                                                                           """)) {

            assertTrue(result.next());

            assertEquals("DBOPS_APP_RH", result.getString(1));
            assertEquals("DBOPS_META_RH", result.getString(2));
            assertNull(result.getString(3));
            assertEquals("FREEPDB1", result.getString(4));
        }

        try (Statement statement = connection.createStatement(); ResultSet result = statement.executeQuery("""
                                                                                                           SELECT COUNT(*)
                                                                                                           FROM db_project
                                                                                                           """)) {

            assertTrue(result.next());
            assertTrue(result.getLong(1) >= 0);
        }
    }

    @Configuration(proxyBeanMethods = false)
    @Import(DataSourceAutoConfiguration.class)
    static class MetadataConfiguration {
    }
}
