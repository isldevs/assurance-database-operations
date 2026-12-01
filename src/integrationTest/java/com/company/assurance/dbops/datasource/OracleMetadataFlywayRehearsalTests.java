package com.company.assurance.dbops.datasource;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.Arrays;
import java.util.List;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.datasource.AbstractDriverBasedDataSource;

import com.zaxxer.hikari.HikariDataSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnabledIfEnvironmentVariable(named = "DBOPS_METADATA_REHEARSAL", matches = "true")
public class OracleMetadataFlywayRehearsalTests {

    private static final String RUNTIME_USER = "DBOPS_APP_RH";
    private static final String MIGRATION_USER = "DBOPS_MIG_RH";
    private static final String METADATA_SCHEMA = "DBOPS_META_RH";
    private static final String MIGRATION_PROXY_USER = "DBOPS_MIG_RH[DBOPS_META_RH]";
    private static final String PDB_NAME = "FREEPDB1";
    private static final String MIGRATION_LOCATION = "classpath:db/migration-oracle";

    @Test
    void shouldDisableFlywayDuringNormalRuntime() {

        try (ConfigurableApplicationContext context = startContext("dev")) {

            assertFalse(context.getEnvironment()
                    .getRequiredProperty("spring.flyway.enabled", Boolean.class));

            assertTrue(context.getBeansOfType(Flyway.class)
                    .isEmpty());

            System.out.println("Normal runtime Flyway isolation: PASS");
        }
    }

    @Test
    void shouldValidateMigrationsUsingDedicatedProxyAccount() throws Exception {

        try (ConfigurableApplicationContext context = startContext("dev", "metadata-migration")) {

            assertTrue(context.getEnvironment()
                    .getRequiredProperty("spring.flyway.enabled", Boolean.class));

            HikariDataSource runtimeDataSource = context.getBean(HikariDataSource.class);

            Flyway flyway = context.getBean(Flyway.class);

            var configuration = flyway.getConfiguration();

            var migrationDataSource = configuration.getDataSource();

            // Verify datasource isolation.
            assertNotSame(runtimeDataSource, migrationDataSource);

            // Verify Spring configuration and actual datasource binding.
            verifyMigrationCredentials(context, migrationDataSource);

            // Verify metadata migration configuration.
            assertEquals(METADATA_SCHEMA, configuration.getDefaultSchema());

            assertEquals(List.of(MIGRATION_LOCATION),
                         Arrays.stream(configuration.getLocations())
                                 .map(location -> location.getDescriptor())
                                 .toList());

            System.out.println("Migration configuration binding: PASS");

            // Verify runtime authentication.
            try (Connection connection = runtimeDataSource.getConnection()) {

                verifyIdentity(connection, RUNTIME_USER, METADATA_SCHEMA, null);
            }

            System.out.println("Runtime datasource authentication: PASS");

            // Verify dedicated migration proxy authentication.
            try (Connection connection = migrationDataSource.getConnection()) {

                verifyIdentity(connection, METADATA_SCHEMA, METADATA_SCHEMA, MIGRATION_USER);
            }

            System.out.println("Migration proxy authentication: PASS");

            // Validate only. Never execute migrate(), repair() or clean().
            flyway.validate();

            System.out.println("Oracle migration checksum validation: PASS");

            var info = flyway.info();

            List<String> appliedVersions = Arrays.stream(info.applied())
                    .filter(migration -> migration.getVersion() != null)
                    .map(migration -> migration.getVersion()
                            .getVersion())
                    .toList();

            assertEquals(List.of("1", "2", "3", "4"), appliedVersions);

            assertEquals(0, info.pending().length);

            System.out.println("Applied versions: " + appliedVersions);

            System.out.println("Pending migrations: 0");

            System.out.println("Oracle Flyway isolation verification: PASS");
        }
    }

    private static void verifyMigrationCredentials(ConfigurableApplicationContext context,
                                                   javax.sql.DataSource migrationDataSource) {

        String expectedPassword = System.getenv("METADATA_MIGRATION_PASSWORD");

        assertTrue(expectedPassword != null && !expectedPassword.isBlank(), "Migration password environment variable is missing");

        // Verify resolved Spring properties.
        assertEquals(MIGRATION_PROXY_USER,
                     context.getEnvironment()
                             .getRequiredProperty("spring.flyway.user"));

        assertTrue(expectedPassword.equals(context.getEnvironment()
                .getRequiredProperty("spring.flyway.password")), "Migration password binding mismatch");

        // Verify actual Flyway datasource implementation.
        AbstractDriverBasedDataSource migrationDriverDataSource = assertInstanceOf(AbstractDriverBasedDataSource.class, migrationDataSource);

        assertEquals(MIGRATION_PROXY_USER, migrationDriverDataSource.getUsername());

        assertTrue(expectedPassword.equals(migrationDriverDataSource.getPassword()), "Migration datasource password mismatch");

        assertEquals(context.getEnvironment()
                .getRequiredProperty("spring.flyway.url"), migrationDriverDataSource.getUrl());

        System.out.println("Migration username binding: PASS");

        System.out.println("Migration password binding: PASS");

        System.out.println("Migration JDBC URL binding: PASS");
    }

    private static ConfigurableApplicationContext startContext(String... profiles) {

        return new SpringApplicationBuilder(MetadataConfiguration.class).profiles(profiles)
                .web(WebApplicationType.NONE)
                .run();
    }

    private static void verifyIdentity(Connection connection,
                                       String expectedUser,
                                       String expectedSchema,
                                       String expectedProxy) throws Exception {

        assertEquals("Oracle",
                     connection.getMetaData()
                             .getDatabaseProductName());

        try (Statement statement = connection.createStatement(); ResultSet result = statement.executeQuery("""
                                                                                                           SELECT SYS_CONTEXT('USERENV', 'SESSION_USER'),
                                                                                                                  SYS_CONTEXT('USERENV', 'CURRENT_SCHEMA'),
                                                                                                                  SYS_CONTEXT('USERENV', 'PROXY_USER'),
                                                                                                                  SYS_CONTEXT('USERENV', 'CON_NAME')
                                                                                                           FROM dual
                                                                                                           """)) {

            assertTrue(result.next());

            assertEquals(expectedUser, result.getString(1));
            assertEquals(expectedSchema, result.getString(2));
            assertEquals(expectedProxy, result.getString(3));
            assertEquals(PDB_NAME, result.getString(4));
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ImportAutoConfiguration({DataSourceAutoConfiguration.class, FlywayAutoConfiguration.class})
    static class MetadataConfiguration {

        @Bean
        FlywayMigrationStrategy validationOnlyMigrationStrategy() {

            // Prevent automatic migration during context startup.
            return flyway -> {
            };
        }
    }
}
