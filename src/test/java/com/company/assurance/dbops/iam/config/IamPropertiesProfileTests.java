package com.company.assurance.dbops.iam.config;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;

public class IamPropertiesProfileTests {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner().withUserConfiguration(PropertiesScanConfiguration.class);

    @ParameterizedTest
    @ValueSource(strings = {"dev", "test", "oauth2-test", "local", "default"})
    void shouldNotRegisterIamPropertiesOutsideDeploymentProfiles(String profile) {

        contextRunner.withInitializer(context -> context.getEnvironment()
                .setActiveProfiles(profile))
                .run(context -> {
                    assertThat(context).hasNotFailed();

                    assertThat(context).doesNotHaveBean(IamProperties.class);
                });
    }

    @ParameterizedTest
    @ValueSource(strings = {"uat", "stage", "prod"})
    void shouldFailWhenRequiredIamConfigurationIsMissing(String profile) {

        contextRunner.withInitializer(context -> context.getEnvironment()
                .setActiveProfiles(profile))
                .withPropertyValues("dbops.iam.wso2.issuer-uri=http://localhost")
                .run(context -> {
                    assertThat(context).hasFailed();

                    assertThat(context.getStartupFailure()).hasRootCauseInstanceOf(IllegalArgumentException.class);
                });
    }

    @Configuration(proxyBeanMethods = false)
    @ConfigurationPropertiesScan(basePackageClasses = IamProperties.class)
    static class PropertiesScanConfiguration {
    }
}
