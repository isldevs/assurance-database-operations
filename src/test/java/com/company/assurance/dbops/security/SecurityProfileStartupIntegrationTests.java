package com.company.assurance.dbops.security;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.Banner;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import com.company.assurance.dbops.security.oauth2.OAuth2AuthenticationEntryPoint;

import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.Mockito.mock;

@Execution(ExecutionMode.SAME_THREAD)
public class SecurityProfileStartupIntegrationTests {

    private static final AtomicInteger INFRASTRUCTURE_INITIALIZATIONS = new AtomicInteger();

    private static final String LOCAL_CHAIN = "localSecurityFilterChain";

    private static final String TEST_CHAIN = "testSecurityFilterChain";

    private static final String OAUTH2_CHAIN = "oauth2SecurityFilterChain";

    private static final String DENY_ALL_CHAIN = "denyAllSecurityFilterChain";

    private static final String CONFLICTING_PROFILES_MESSAGE = "Conflicting security profiles";

    // ==================================================
    // Conflicting security profiles
    // ==================================================

    @ParameterizedTest(name = "{0}")
    @MethodSource("conflictingSecurityProfiles")
    void rejectsStartupWhenSecurityProfilesConflict(String scenario,
                                                    String[] profiles) {

        INFRASTRUCTURE_INITIALIZATIONS.set(0);

        Throwable failure = catchThrowable(() -> {
            try (var context = startApplication(profiles)) {
                // Unexpected successful startup.
            }
        });

        assertThat(failure).as("Application startup must fail: %s", scenario)
                .isNotNull();

        assertThat(rootCause(failure)).isInstanceOf(IllegalStateException.class)
                .hasMessage(CONFLICTING_PROFILES_MESSAGE);

        assertThat(INFRASTRUCTURE_INITIALIZATIONS.get()).as("Web server factory must not be initialized")
                .isZero();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("conflictingDefaultProfiles")
    void rejectsConflictingDefaultProfilesBeforeInfrastructureInitialization(String scenario,
                                                                             String[] defaultProfiles) {

        INFRASTRUCTURE_INITIALIZATIONS.set(0);

        Throwable failure = catchThrowable(() -> {
            try (var context = startApplicationWithDefaults(new String[]{}, defaultProfiles)) {

                // Unexpected successful startup.
            }
        });

        assertThat(failure).as("Conflicting default profiles must reject startup: %s", scenario)
                .isNotNull();

        assertThat(rootCause(failure)).isInstanceOf(IllegalStateException.class)
                .hasMessage(CONFLICTING_PROFILES_MESSAGE);

        assertThat(INFRASTRUCTURE_INITIALIZATIONS.get()).isZero();
    }

    static Stream<Arguments> conflictingDefaultProfiles() {

        return Stream.of(Arguments.of("DP01 - Default local and test", new String[]{"local", "test"}),
                         Arguments.of("DP02 - Default local and OAuth2", new String[]{"local", "oauth2"}),
                         Arguments.of("DP03 - Default test and OAuth2", new String[]{"test", "oauth2"}),
                         Arguments.of("DP04 - All default security profiles", new String[]{"local", "test", "oauth2"}));
    }

    @Test
    void activeSecurityProfileOverridesConflictingDefaultProfiles() {

        try (var context = startApplicationWithDefaults(new String[]{"oauth2"}, new String[]{"local", "test"})) {

            assertThat(context.isActive()).isTrue();

            assertThat(context.getBeansOfType(SecurityFilterChain.class)).containsOnlyKeys(OAUTH2_CHAIN);

            assertThat(context.containsBean("localUserDetailsService")).isFalse();

            assertThat(context.containsBean("localPasswordEncoder")).isFalse();
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("validDefaultProfiles")
    void startsApplicationWithValidDefaultSecurityProfile(String scenario,
                                                          String[] defaultProfiles,
                                                          String expectedChain) {

        try (var context = startApplicationWithDefaults(new String[]{}, defaultProfiles)) {

            assertThat(context.isActive()).as("Application must start: %s", scenario)
                    .isTrue();

            assertThat(context.getEnvironment()
                    .getActiveProfiles()).isEmpty();

            assertThat(context.getBeansOfType(SecurityFilterChain.class)).containsOnlyKeys(expectedChain);
        }
    }

    static Stream<Arguments> validDefaultProfiles() {

        return Stream.of(Arguments.of("VD01 - Default local", new String[]{"local"}, LOCAL_CHAIN),
                         Arguments.of("VD02 - Default test", new String[]{"test"}, TEST_CHAIN),
                         Arguments.of("VD03 - Default OAuth2", new String[]{"oauth2"}, OAUTH2_CHAIN),
                         Arguments.of("VD04 - Default auxiliary profile", new String[]{"oauth2-test"}, DENY_ALL_CHAIN));
    }

    @Test
    void initializesInfrastructureWhenSecurityProfilesAreValid() {

        INFRASTRUCTURE_INITIALIZATIONS.set(0);

        try (var context = startApplication("local")) {

            assertThat(context.isActive()).isTrue();

            assertThat(INFRASTRUCTURE_INITIALIZATIONS.get()).isEqualTo(1);
        }
    }

    static Stream<Arguments> conflictingSecurityProfiles() {

        return Stream.of(Arguments.of("SR01 - Local and test", new String[]{"local", "test"}),
                         Arguments.of("SR02 - Local and OAuth2", new String[]{"local", "oauth2"}),
                         Arguments.of("SR03 - Test and OAuth2", new String[]{"test", "oauth2"}),
                         Arguments.of("SR04 - All security profiles", new String[]{"local", "test", "oauth2"}));
    }

    // ==================================================
    // Valid security profile combinations
    // ==================================================

    @ParameterizedTest(name = "{0}")
    @MethodSource("validSecurityProfiles")
    void startsApplicationWithExpectedSecurityProfile(String scenario,
                                                      String[] profiles,
                                                      String expectedChain) {

        try (var context = startApplication(profiles)) {

            assertThat(context.isActive()).as("Application context must be active: %s", scenario)
                    .isTrue();

            assertThat(context.getEnvironment()
                    .getActiveProfiles()).containsExactlyInAnyOrder(profiles);

            assertThat(context.getBeansOfType(SecurityFilterChain.class)).containsOnlyKeys(expectedChain);

            boolean localAuthenticationEnabled = LOCAL_CHAIN.equals(expectedChain);

            assertThat(context.containsBean("localUserDetailsService")).isEqualTo(localAuthenticationEnabled);

            assertThat(context.containsBean("localPasswordEncoder")).isEqualTo(localAuthenticationEnabled);
        }
    }

    static Stream<Arguments> validSecurityProfiles() {

        return Stream.of(Arguments.of("SR05 - No security profile", new String[]{}, DENY_ALL_CHAIN),
                         Arguments.of("SR06 - Local only", new String[]{"local"}, LOCAL_CHAIN),
                         Arguments.of("SR07 - Test only", new String[]{"test"}, TEST_CHAIN),
                         Arguments.of("SR08 - OAuth2 only", new String[]{"oauth2"}, OAUTH2_CHAIN),
                         Arguments.of("SR09 - Auxiliary profile only", new String[]{"oauth2-test"}, DENY_ALL_CHAIN),
                         Arguments.of("SR10 - OAuth2 with auxiliary profile", new String[]{"oauth2", "oauth2-test"}, OAUTH2_CHAIN),
                         Arguments.of("SR11 - Unknown deployment profile", new String[]{"production"}, DENY_ALL_CHAIN));
    }

    // ==================================================
    // Application startup support
    // ==================================================

    private static ConfigurableApplicationContext startApplication(String... profiles) {

        return startApplicationWithDefaults(profiles, new String[]{"default"});
    }

    private static ConfigurableApplicationContext startApplicationWithDefaults(String[] activeProfiles,
                                                                               String[] defaultProfiles) {

        return new SpringApplicationBuilder(StartupTestConfiguration.class).web(WebApplicationType.SERVLET)
                .bannerMode(Banner.Mode.OFF)
                .logStartupInfo(false)
                .registerShutdownHook(false)
                .run("--spring.profiles.active=" + String.join(",", activeProfiles),
                     "--spring.profiles.default=" + String.join(",", defaultProfiles),
                     "--spring.config.location=" + "optional:classpath:/security-startup-test/",
                     "--server.port=0",
                     "--server.address=127.0.0.1",
                     "--dbops.security.local.username=profile-test-user",
                     "--dbops.security.local.password=test-only-password");
    }

    private static Throwable rootCause(Throwable throwable) {

        Throwable current = throwable;

        while (current.getCause() != null && current.getCause() != current) {

            current = current.getCause();
        }

        return current;
    }

    // ==================================================
    // Isolated Spring Boot application
    // ==================================================

    @TestConfiguration(proxyBeanMethods = false)
    @EnableWebMvc
    @EnableWebSecurity
    @Import({SecurityConfig.class, CustomAuthenticationEntryPoint.class, CustomAccessDeniedHandler.class, CustomSpringSecurityErrorResponse.class, OAuth2AuthenticationEntryPoint.class})
    static class StartupTestConfiguration {

        @Bean
        TomcatServletWebServerFactory servletWebServerFactory() {

            INFRASTRUCTURE_INITIALIZATIONS.incrementAndGet();

            var factory = new TomcatServletWebServerFactory();

            factory.setPort(0);
            factory.setAddress(java.net.InetAddress.getLoopbackAddress());

            return factory;
        }

        @Bean
        ObjectMapper objectMapper() {

            return new ObjectMapper();
        }

        @Bean
        JwtDecoder jwtDecoder() {

            return mock(JwtDecoder.class);
        }

        @Bean
        JwtAuthenticationConverter jwtAuthenticationConverter() {

            return new JwtAuthenticationConverter();
        }
    }
}
