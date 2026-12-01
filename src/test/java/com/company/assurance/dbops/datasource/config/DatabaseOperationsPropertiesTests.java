package com.company.assurance.dbops.datasource.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;

public class DatabaseOperationsPropertiesTests {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner().withUserConfiguration(TestConfiguration.class);

    @Test
    void acceptsMissingStaticRegistrations() {

        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();

            var properties = context.getBean(DatabaseOperationsProperties.class);

            assertThat(properties.registrations()).isEmpty();
            assertThat(properties.maximumTotalConnections()).isEqualTo(24);
            assertThat(properties.isRegistrationKeysUnique()).isTrue();
            assertThat(properties.isConnectionBudgetValid()).isTrue();
        });
    }

    @Test
    void acceptsExplicitlyEmptyStaticRegistrations() {

        contextRunner.withPropertyValues("db-operations.registrations=")
                .run(context -> {
                    assertThat(context).hasNotFailed();

                    var properties = context.getBean(DatabaseOperationsProperties.class);

                    assertThat(properties.registrations()).isEmpty();
                });
    }

    @Test
    void acceptsValidConnectionBudgetWithoutRegistrations() {

        contextRunner.withPropertyValues("db-operations.maximum-total-connections=10")
                .run(context -> {
                    assertThat(context).hasNotFailed();

                    var properties = context.getBean(DatabaseOperationsProperties.class);

                    assertThat(properties.maximumTotalConnections()).isEqualTo(10);

                    assertThat(properties.registrations()).isEmpty();
                });
    }

    @Test
    void rejectsZeroConnectionBudget() {

        contextRunner.withPropertyValues("db-operations.maximum-total-connections=0")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void rejectsConnectionBudgetAboveMaximum() {

        contextRunner.withPropertyValues("db-operations.maximum-total-connections=101")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void acceptsValidStaticRegistration() {

        contextRunner.withPropertyValues(validRegistration(0))
                .withPropertyValues("db-operations.maximum-total-connections=3")
                .run(context -> {
                    assertThat(context).hasNotFailed();

                    var properties = context.getBean(DatabaseOperationsProperties.class);

                    assertThat(properties.registrations()).hasSize(1);
                    assertThat(properties.isConnectionBudgetValid()).isTrue();
                });
    }

    @Test
    void rejectsDuplicateRegistrationKeys() {

        contextRunner.withPropertyValues(validRegistration(0))
                .withPropertyValues(validRegistration(1))
                .run(context -> {
                    assertThat(context).hasFailed();

                    assertThat(context.getStartupFailure()).hasStackTraceContaining("Duplicate project/environment/datasource registration");
                });
    }

    @Test
    void rejectsEnabledPoolsExceedingConnectionBudget() {

        contextRunner.withPropertyValues(validRegistration(0))
                .withPropertyValues("db-operations.maximum-total-connections=1")
                .run(context -> {
                    assertThat(context).hasFailed();

                    assertThat(context.getStartupFailure()).hasStackTraceContaining("Enabled pools exceed maximum-total-connections");
                });
    }

    @Test
    void rejectsInvalidNestedPoolConfiguration() {

        contextRunner.withPropertyValues(validRegistration(0))
                .withPropertyValues("db-operations.registrations[0].pool.minimum-idle=3")
                .run(context -> {
                    assertThat(context).hasFailed();

                    assertThat(context.getStartupFailure()).hasStackTraceContaining("minimum-idle must not exceed maximum-pool-size");
                });
    }

    private static String[] validRegistration(int index) {

        String prefix = "db-operations.registrations[" + index + "].";

        return new String[]{prefix + "project-code=DEMO", prefix + "environment=UAT", prefix + "data-source-code=CORE_DB", prefix + "engine=POSTGRESQL", prefix + "jdbc-url=jdbc:postgresql://127.0.0.1:1/unused", prefix + "username=test", prefix + "password=test-fixture-not-a-real-secret", prefix + "enabled=true", prefix + "pool.maximum-pool-size=2", prefix + "pool.minimum-idle=0"};
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(DatabaseOperationsProperties.class)
    static class TestConfiguration {
    }
}
