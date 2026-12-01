package com.company.assurance.dbops.support;

import java.time.Duration;

import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

public abstract class PostgreSqlIntegrationTestSupport {

    private static final String POSTGRES_IMAGE = "postgres:17-alpine";
    private static final String DATABASE_NAME = "dbops_concurrency_test";
    private static final String DATABASE_USERNAME = "dbops_test";
    private static final String DATABASE_PASSWORD = "dbops_test_password";

    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(DockerImageName.parse(POSTGRES_IMAGE)).withDatabaseName(DATABASE_NAME)
            .withUsername(DATABASE_USERNAME)
            .withPassword(DATABASE_PASSWORD)
            .withStartupTimeout(Duration.ofMinutes(2));

    static {
        POSTGRES.start();
    }

    @DynamicPropertySource
    static void configurePostgreSql(DynamicPropertyRegistry registry) {

        // Metadata datasource
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);

        registry.add("spring.datasource.username", POSTGRES::getUsername);

        registry.add("spring.datasource.password", POSTGRES::getPassword);

        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");

        // Connection pool
        registry.add("spring.datasource.hikari.pool-name", () -> "dbops-concurrency-test");

        registry.add("spring.datasource.hikari.maximum-pool-size", () -> 8);

        registry.add("spring.datasource.hikari.minimum-idle", () -> 1);

        registry.add("spring.datasource.hikari.connection-timeout", () -> 5000);

        registry.add("spring.datasource.hikari.validation-timeout", () -> 3000);

        registry.add("spring.datasource.hikari.transaction-isolation", () -> "TRANSACTION_READ_COMMITTED");

        // Database migration
        registry.add("spring.flyway.enabled", () -> true);

        registry.add("spring.flyway.url", POSTGRES::getJdbcUrl);

        registry.add("spring.flyway.user", POSTGRES::getUsername);

        registry.add("spring.flyway.password", POSTGRES::getPassword);

        registry.add("spring.flyway.clean-disabled", () -> true);

        registry.add("spring.flyway.locations", () -> "classpath:db/migration");
    }
}
