package com.company.assurance.dbops.security;

import java.net.InetAddress;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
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

    private static final String REQUIRED_PROFILE_MESSAGE = "An explicit application profile is required: dev, uat, stage or prod";

    private static final String UNSUPPORTED_PROFILE_MESSAGE = "Unsupported application profiles: ";

    private static final String CONFLICTING_PROFILE_MESSAGE = "Exactly one application profile must be active. Found: ";

    private static final List<String> SUPPORTED_PROFILES = List.of("dev", "uat", "stage", "prod", "test", "oauth2-test");

    private static final List<String> UNSUPPORTED_PROFILES = List.of("local",
                                                                     "oauth2",
                                                                     "wso2",
                                                                     "sit",
                                                                     "production",
                                                                     "monitoring",
                                                                     "metrics",
                                                                     "security-profile-probe",
                                                                     "unknown",
                                                                     "default",
                                                                     "DEV",
                                                                     "PROD");

    // ==================================================
    // Valid standalone application startup
    // ==================================================

    @ParameterizedTest(name = "Starts application with profile: {0}")
    @MethodSource("validStandaloneProfiles")
    void startsApplicationWithValidStandaloneProfile(String profile,
                                                     String expectedChain) {

        assertStartupAccepted(new String[]{profile}, new String[]{"default"}, expectedChain);
    }

    static Stream<Arguments> validStandaloneProfiles() {

        return Stream.of(Arguments.of("dev", LOCAL_CHAIN),
                         Arguments.of("uat", OAUTH2_CHAIN),
                         Arguments.of("stage", OAUTH2_CHAIN),
                         Arguments.of("prod", OAUTH2_CHAIN),
                         Arguments.of("test", TEST_CHAIN),
                         Arguments.of("oauth2-test", OAUTH2_CHAIN));
    }

    // ==================================================
    // Conflicting supported profiles
    // ==================================================

    @ParameterizedTest(name = "Rejects conflicting profiles: {0}, {1}")
    @MethodSource("conflictingSupportedProfiles")
    void rejectsConflictingSupportedProfiles(String firstProfile,
                                             String secondProfile) {

        assertStartupRejected(firstProfile + ", " + secondProfile,
                              new String[]{firstProfile, secondProfile},
                              new String[]{"default"},
                              CONFLICTING_PROFILE_MESSAGE + firstProfile + ", " + secondProfile);
    }

    static Stream<Arguments> conflictingSupportedProfiles() {

        return IntStream.range(0, SUPPORTED_PROFILES.size())
                .boxed()
                .flatMap(first -> IntStream.range(first + 1, SUPPORTED_PROFILES.size())
                        .mapToObj(second -> Arguments.of(SUPPORTED_PROFILES.get(first), SUPPORTED_PROFILES.get(second))));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("multipleSupportedProfiles")
    void rejectsMultipleSupportedProfiles(String scenario,
                                          String[] activeProfiles) {

        assertStartupRejected(scenario, activeProfiles, new String[]{"default"}, CONFLICTING_PROFILE_MESSAGE + String.join(", ", activeProfiles));
    }

    static Stream<Arguments> multipleSupportedProfiles() {

        return Stream.of(Arguments.of("All deployment profiles", new String[]{"dev", "uat", "stage", "prod"}),
                         Arguments.of("All JWT deployment profiles", new String[]{"uat", "stage", "prod"}),
                         Arguments.of("Production with both test profiles", new String[]{"prod", "test", "oauth2-test"}),
                         Arguments.of("All supported profiles", SUPPORTED_PROFILES.toArray(String[]::new)));
    }

    // ==================================================
    // Unsupported standalone profiles
    // ==================================================

    @ParameterizedTest(name = "Rejects unsupported profile: {0}")
    @MethodSource("unsupportedProfiles")
    void rejectsUnsupportedStandaloneProfile(String profile) {

        assertStartupRejected(profile, new String[]{profile}, new String[]{"default"}, UNSUPPORTED_PROFILE_MESSAGE + profile);
    }

    static Stream<String> unsupportedProfiles() {

        return UNSUPPORTED_PROFILES.stream();
    }

    // ==================================================
    // Supported and unsupported profile combinations
    // ==================================================

    @ParameterizedTest(name = "Rejects auxiliary profile: {0}, {1}")
    @MethodSource("mixedProfileCombinations")
    void rejectsUnsupportedProfileWithSupportedProfile(String supportedProfile,
                                                       String unsupportedProfile) {

        assertStartupRejected(supportedProfile + ", " + unsupportedProfile,
                              new String[]{supportedProfile, unsupportedProfile},
                              new String[]{"default"},
                              UNSUPPORTED_PROFILE_MESSAGE + unsupportedProfile);
    }

    static Stream<Arguments> mixedProfileCombinations() {

        return SUPPORTED_PROFILES.stream()
                .flatMap(supported -> Stream.of("local", "oauth2", "wso2", "monitoring")
                        .map(unsupported -> Arguments.of(supported, unsupported)));
    }

    // ==================================================
    // Legacy application configurations
    // ==================================================

    @ParameterizedTest(name = "{0}")
    @MethodSource("legacyProfileCombinations")
    void rejectsLegacyProfileCombinations(String scenario,
                                          String[] activeProfiles,
                                          String expectedUnsupportedProfiles) {

        assertStartupRejected(scenario, activeProfiles, new String[]{"default"}, UNSUPPORTED_PROFILE_MESSAGE + expectedUnsupportedProfiles);
    }

    static Stream<Arguments> legacyProfileCombinations() {

        return Stream.of(Arguments.of("Legacy DEV Basic Authentication", new String[]{"dev", "local"}, "local"),
                         Arguments.of("Legacy DEV OAuth2", new String[]{"dev", "oauth2"}, "oauth2"),
                         Arguments.of("Legacy DEV WSO2", new String[]{"dev", "oauth2", "wso2"}, "oauth2, wso2"),
                         Arguments.of("Legacy UAT WSO2", new String[]{"uat", "oauth2", "wso2"}, "oauth2, wso2"),
                         Arguments.of("Legacy production WSO2", new String[]{"prod", "oauth2", "wso2"}, "oauth2, wso2"),
                         Arguments.of("Legacy JWT integration testing", new String[]{"oauth2", "oauth2-test"}, "oauth2"),
                         Arguments.of("All legacy authentication profiles", new String[]{"local", "oauth2", "wso2"}, "local, oauth2, wso2"));
    }

    // ==================================================
    // Missing explicit active profile
    // ==================================================

    @Test
    void rejectsStartupWithoutActiveProfile() {

        assertStartupRejected("No explicit active profile", new String[]{}, new String[]{"default"}, REQUIRED_PROFILE_MESSAGE);
    }

    // ==================================================
    // Default-only profile activation
    // ==================================================

    @ParameterizedTest(name = "Rejects default-only profile: {0}")
    @MethodSource("defaultOnlyProfiles")
    void rejectsDefaultOnlyProfile(String profile) {

        assertStartupRejected("Default-only profile: " + profile, new String[]{}, new String[]{profile}, REQUIRED_PROFILE_MESSAGE);
    }

    static Stream<String> defaultOnlyProfiles() {

        return Stream.concat(SUPPORTED_PROFILES.stream(), UNSUPPORTED_PROFILES.stream());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("multipleDefaultProfiles")
    void rejectsMultipleDefaultProfiles(String scenario,
                                        String[] defaultProfiles) {

        assertStartupRejected(scenario, new String[]{}, defaultProfiles, REQUIRED_PROFILE_MESSAGE);
    }

    static Stream<Arguments> multipleDefaultProfiles() {

        return Stream.of(Arguments.of("Conflicting deployment defaults", new String[]{"dev", "prod"}),
                         Arguments.of("Conflicting test defaults", new String[]{"test", "oauth2-test"}),
                         Arguments.of("Legacy authentication defaults", new String[]{"local", "oauth2", "wso2"}),
                         Arguments.of("Deployment and test defaults", new String[]{"prod", "test"}),
                         Arguments.of("Unsupported auxiliary defaults", new String[]{"monitoring", "unknown"}));
    }

    // ==================================================
    // Active profile precedence
    // ==================================================

    @ParameterizedTest(name = "{0}")
    @MethodSource("activeProfilesWithDefaults")
    void activeProfileOverridesDefaultProfiles(String scenario,
                                               String activeProfile,
                                               String[] defaultProfiles,
                                               String expectedChain) {

        assertStartupAccepted(new String[]{activeProfile}, defaultProfiles, expectedChain);
    }

    static Stream<Arguments> activeProfilesWithDefaults() {

        return Stream.of(Arguments.of("DEV overrides production defaults", "dev", new String[]{"prod"}, LOCAL_CHAIN),
                         Arguments.of("UAT overrides development defaults", "uat", new String[]{"dev"}, OAUTH2_CHAIN),
                         Arguments.of("STAGE overrides test defaults", "stage", new String[]{"test"}, OAUTH2_CHAIN),
                         Arguments.of("PROD overrides Basic Auth defaults", "prod", new String[]{"dev", "local"}, OAUTH2_CHAIN),
                         Arguments.of("PROD overrides conflicting defaults", "prod", new String[]{"dev", "test", "oauth2-test"}, OAUTH2_CHAIN),
                         Arguments.of("TEST overrides production defaults", "test", new String[]{"prod"}, TEST_CHAIN),
                         Arguments.of("JWT test overrides deployment defaults", "oauth2-test", new String[]{"uat", "stage", "prod"}, OAUTH2_CHAIN),
                         Arguments.of("UAT overrides unsupported defaults", "uat", new String[]{"monitoring", "unknown"}, OAUTH2_CHAIN));
    }

    // ==================================================
    // Validation precedence
    // ==================================================

    @Test
    void unsupportedProfileRejectionTakesPrecedenceOverConflict() {

        assertStartupRejected("Unsupported profile takes precedence",
                              new String[]{"dev", "prod", "local"},
                              new String[]{"default"},
                              UNSUPPORTED_PROFILE_MESSAGE + "local");
    }

    @Test
    void validDefaultCannotBypassConflictingActiveProfiles() {

        assertStartupRejected("Valid default with conflicting active profiles",
                              new String[]{"prod", "test"},
                              new String[]{"uat"},
                              CONFLICTING_PROFILE_MESSAGE + "prod, test");
    }

    @Test
    void validDefaultCannotBypassUnsupportedActiveProfile() {

        assertStartupRejected("Valid default with unsupported active profile",
                              new String[]{"unknown"},
                              new String[]{"prod"},
                              UNSUPPORTED_PROFILE_MESSAGE + "unknown");
    }

    @Test
    void rejectsMetadataMigrationDuringWebStartup() {

        assertStartupRejected("Metadata migration during web startup",
                              new String[]{"dev", SecurityProfiles.METADATA_MIGRATION},
                              new String[]{"default"},
                              "Metadata migration requires a non-web application context");
    }

    // ==================================================
    // Startup assertions
    // ==================================================

    private static void assertStartupAccepted(String[] activeProfiles,
                                              String[] defaultProfiles,
                                              String expectedChain) {

        INFRASTRUCTURE_INITIALIZATIONS.set(0);

        try (var context = startApplication(activeProfiles, defaultProfiles)) {

            assertThat(context.isActive()).as("Application context must be active")
                    .isTrue();

            assertThat(context.getEnvironment()
                    .getActiveProfiles()).containsExactly(activeProfiles);

            assertThat(context.getBeansOfType(SecurityFilterChain.class)).containsOnlyKeys(expectedChain);

            boolean basicAuthentication = LOCAL_CHAIN.equals(expectedChain);

            assertThat(context.containsBean("localUserDetailsService")).isEqualTo(basicAuthentication);

            assertThat(context.containsBean("localPasswordEncoder")).isEqualTo(basicAuthentication);

            assertThat(INFRASTRUCTURE_INITIALIZATIONS.get()).as("Web server factory must initialize exactly once")
                    .isEqualTo(1);
        }
    }

    private static void assertStartupRejected(String scenario,
                                              String[] activeProfiles,
                                              String[] defaultProfiles,
                                              String expectedMessage) {

        INFRASTRUCTURE_INITIALIZATIONS.set(0);

        Throwable failure = catchThrowable(() -> {
            try (var context = startApplication(activeProfiles, defaultProfiles)) {

                // Unexpected successful startup.
            }
        });

        assertThat(failure).as("Application startup must fail: %s", scenario)
                .isNotNull();

        assertThat(rootCause(failure)).as("Startup rejection reason: %s", scenario)
                .isInstanceOf(IllegalStateException.class)
                .hasMessage(expectedMessage);

        assertThat(INFRASTRUCTURE_INITIALIZATIONS.get()).as("Web server factory must not initialize: %s", scenario)
                .isZero();
    }

    // ==================================================
    // Application startup support
    // ==================================================

    private static ConfigurableApplicationContext startApplication(String[] activeProfiles,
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
            factory.setAddress(InetAddress.getLoopbackAddress());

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
