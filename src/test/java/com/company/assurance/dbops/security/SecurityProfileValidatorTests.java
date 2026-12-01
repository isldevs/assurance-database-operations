package com.company.assurance.dbops.security;

import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.env.Profiles;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class SecurityProfileValidatorTests {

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
    // Valid standalone profiles
    // ==================================================

    @ParameterizedTest(name = "Accepts standalone profile: {0}")
    @ValueSource(strings = {"dev", "uat", "stage", "prod", "test", "oauth2-test"})
    void acceptsValidStandaloneProfile(String profile) {

        var environment = createEnvironment(new String[]{profile}, new String[]{"default"});

        assertThatCode(() -> SecurityProfileValidator.validate(environment)).doesNotThrowAnyException();
    }

    // ==================================================
    // Authentication mode consistency
    // ==================================================

    @ParameterizedTest(name = "Authentication mode for profile: {0}")
    @MethodSource("authenticationModes")
    void enablesExactlyOneExpectedAuthenticationMode(String profile,
                                                     boolean expectedBasicAuthentication,
                                                     boolean expectedJwtAuthentication,
                                                     boolean expectedTestAuthentication) {

        var environment = createEnvironment(new String[]{profile}, new String[]{"default"});

        SecurityProfileValidator.validate(environment);

        assertThat(matches(environment, SecurityProfiles.BASIC_AUTH)).isEqualTo(expectedBasicAuthentication);

        assertThat(matches(environment, SecurityProfiles.JWT_ENABLED)).isEqualTo(expectedJwtAuthentication);

        assertThat(matches(environment, SecurityProfiles.TEST_AUTH)).isEqualTo(expectedTestAuthentication);

        assertThat(matches(environment, SecurityProfiles.DENY_ALL)).isFalse();
    }

    static Stream<Arguments> authenticationModes() {

        return Stream.of(Arguments.of("dev", true, false, false),
                         Arguments.of("uat", false, true, false),
                         Arguments.of("stage", false, true, false),
                         Arguments.of("prod", false, true, false),
                         Arguments.of("test", false, false, true),
                         Arguments.of("oauth2-test", false, true, false));
    }

    // ==================================================
    // JWT deployment and test isolation
    // ==================================================

    @ParameterizedTest(name = "JWT isolation for profile: {0}")
    @MethodSource("jwtAuthenticationModes")
    void isolatesDeploymentAndTestJwtAuthentication(String profile,
                                                    boolean expectedDeploymentJwt,
                                                    boolean expectedTestJwt) {

        var environment = createEnvironment(new String[]{profile}, new String[]{"default"});

        SecurityProfileValidator.validate(environment);

        assertThat(matches(environment, SecurityProfiles.JWT_AUTH)).isEqualTo(expectedDeploymentJwt);

        assertThat(matches(environment, SecurityProfiles.JWT_TEST_AUTH)).isEqualTo(expectedTestJwt);

        assertThat(matches(environment, SecurityProfiles.JWT_ENABLED)).isEqualTo(expectedDeploymentJwt || expectedTestJwt);
    }

    static Stream<Arguments> jwtAuthenticationModes() {

        return Stream.of(Arguments.of("dev", false, false),
                         Arguments.of("uat", true, false),
                         Arguments.of("stage", true, false),
                         Arguments.of("prod", true, false),
                         Arguments.of("test", false, false),
                         Arguments.of("oauth2-test", false, true));
    }

    // ==================================================
    // Conflicting supported profiles
    // ==================================================

    @ParameterizedTest(name = "Rejects conflicting profiles: {0}, {1}")
    @MethodSource("conflictingSupportedProfiles")
    void rejectsConflictingSupportedProfiles(String firstProfile,
                                             String secondProfile) {

        var environment = createEnvironment(new String[]{firstProfile, secondProfile}, new String[]{"default"});

        assertThatThrownBy(() -> SecurityProfileValidator.validate(environment)).isInstanceOf(IllegalStateException.class)
                .hasMessage(CONFLICTING_PROFILE_MESSAGE + firstProfile + ", " + secondProfile);

        assertDenyAllAuthentication(environment);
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

        var environment = createEnvironment(activeProfiles, new String[]{"default"});

        assertThatThrownBy(() -> SecurityProfileValidator.validate(environment)).isInstanceOf(IllegalStateException.class)
                .hasMessage(CONFLICTING_PROFILE_MESSAGE + String.join(", ", activeProfiles));

        assertDenyAllAuthentication(environment);
    }

    static Stream<Arguments> multipleSupportedProfiles() {

        return Stream.of(Arguments.of("All deployment profiles", new String[]{"dev", "uat", "stage", "prod"}),
                         Arguments.of("Deployment and both test profiles", new String[]{"prod", "test", "oauth2-test"}),
                         Arguments.of("Multiple JWT deployment profiles", new String[]{"uat", "stage", "prod"}),
                         Arguments.of("All supported profiles", SUPPORTED_PROFILES.toArray(String[]::new)));
    }

    // ==================================================
    // Unsupported standalone profiles
    // ==================================================

    @ParameterizedTest(name = "Rejects unsupported profile: {0}")
    @MethodSource("unsupportedProfiles")
    void rejectsUnsupportedStandaloneProfile(String profile) {

        var environment = createEnvironment(new String[]{profile}, new String[]{"default"});

        assertThatThrownBy(() -> SecurityProfileValidator.validate(environment)).isInstanceOf(IllegalStateException.class)
                .hasMessage(UNSUPPORTED_PROFILE_MESSAGE + profile);

        assertDenyAllAuthentication(environment);
    }

    static Stream<String> unsupportedProfiles() {

        return UNSUPPORTED_PROFILES.stream();
    }

    // ==================================================
    // Unsupported profiles mixed with supported profiles
    // ==================================================

    @ParameterizedTest(name = "Rejects mixed profiles: {0}, {1}")
    @MethodSource("mixedSupportedAndUnsupportedProfiles")
    void rejectsUnsupportedProfileWithSupportedProfile(String supportedProfile,
                                                       String unsupportedProfile) {

        var environment = createEnvironment(new String[]{supportedProfile, unsupportedProfile}, new String[]{"default"});

        assertThatThrownBy(() -> SecurityProfileValidator.validate(environment)).isInstanceOf(IllegalStateException.class)
                .hasMessage(UNSUPPORTED_PROFILE_MESSAGE + unsupportedProfile);
    }

    static Stream<Arguments> mixedSupportedAndUnsupportedProfiles() {

        return SUPPORTED_PROFILES.stream()
                .flatMap(supported -> UNSUPPORTED_PROFILES.stream()
                        .map(unsupported -> Arguments.of(supported, unsupported)));
    }

    // ==================================================
    // Legacy profile combinations
    // ==================================================

    @ParameterizedTest(name = "{0}")
    @MethodSource("legacyProfileCombinations")
    void rejectsLegacyProfileCombinations(String scenario,
                                          String[] activeProfiles,
                                          String expectedUnsupportedProfiles) {

        var environment = createEnvironment(activeProfiles, new String[]{"default"});

        assertThatThrownBy(() -> SecurityProfileValidator.validate(environment)).isInstanceOf(IllegalStateException.class)
                .hasMessage(UNSUPPORTED_PROFILE_MESSAGE + expectedUnsupportedProfiles);

        assertDenyAllAuthentication(environment);
    }

    static Stream<Arguments> legacyProfileCombinations() {

        return Stream.of(Arguments.of("Legacy development Basic Auth", new String[]{"dev", "local"}, "local"),
                         Arguments.of("Legacy development OAuth2", new String[]{"dev", "oauth2"}, "oauth2"),
                         Arguments.of("Legacy development WSO2", new String[]{"dev", "oauth2", "wso2"}, "oauth2, wso2"),
                         Arguments.of("Legacy UAT WSO2", new String[]{"uat", "oauth2", "wso2"}, "oauth2, wso2"),
                         Arguments.of("Legacy production WSO2", new String[]{"prod", "oauth2", "wso2"}, "oauth2, wso2"),
                         Arguments.of("Legacy OAuth2 integration tests", new String[]{"oauth2", "oauth2-test"}, "oauth2"),
                         Arguments.of("All legacy authentication profiles", new String[]{"local", "oauth2", "wso2"}, "local, oauth2, wso2"));
    }

    // ==================================================
    // Explicit profile activation
    // ==================================================

    @Test
    void rejectsMissingActiveProfile() {

        var environment = createEnvironment(new String[]{}, new String[]{"default"});

        assertThatThrownBy(() -> SecurityProfileValidator.validate(environment)).isInstanceOf(IllegalStateException.class)
                .hasMessage(REQUIRED_PROFILE_MESSAGE);

        assertDenyAllAuthentication(environment);
    }

    @ParameterizedTest(name = "Rejects default-only profile: {0}")
    @MethodSource("allDefaultOnlyProfiles")
    void rejectsDefaultOnlyProfile(String profile) {

        var environment = createEnvironment(new String[]{}, new String[]{profile});

        assertThat(environment.getActiveProfiles()).isEmpty();

        assertThatThrownBy(() -> SecurityProfileValidator.validate(environment)).isInstanceOf(IllegalStateException.class)
                .hasMessage(REQUIRED_PROFILE_MESSAGE);
    }

    static Stream<String> allDefaultOnlyProfiles() {

        return Stream.concat(SUPPORTED_PROFILES.stream(), UNSUPPORTED_PROFILES.stream());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("multipleDefaultProfiles")
    void rejectsMultipleDefaultProfilesWithoutActiveProfile(String scenario,
                                                            String[] defaultProfiles) {

        var environment = createEnvironment(new String[]{}, defaultProfiles);

        assertThatThrownBy(() -> SecurityProfileValidator.validate(environment)).isInstanceOf(IllegalStateException.class)
                .hasMessage(REQUIRED_PROFILE_MESSAGE);
    }

    static Stream<Arguments> multipleDefaultProfiles() {

        return Stream.of(Arguments.of("Conflicting deployment defaults", new String[]{"dev", "prod"}),
                         Arguments.of("Conflicting test defaults", new String[]{"test", "oauth2-test"}),
                         Arguments.of("Legacy authentication defaults", new String[]{"local", "oauth2", "wso2"}),
                         Arguments.of("Deployment and test defaults", new String[]{"prod", "test"}),
                         Arguments.of("Unsupported defaults", new String[]{"monitoring", "unknown"}));
    }

    // ==================================================
    // Active profile precedence
    // ==================================================

    @ParameterizedTest(name = "{0}")
    @MethodSource("activeProfilesWithDefaults")
    void activeProfileOverridesDefaultProfiles(String scenario,
                                               String activeProfile,
                                               String[] defaultProfiles) {

        var environment = createEnvironment(new String[]{activeProfile}, defaultProfiles);

        assertThatCode(() -> SecurityProfileValidator.validate(environment)).doesNotThrowAnyException();

        assertThat(environment.getActiveProfiles()).containsExactly(activeProfile);

        assertThat(matches(environment, SecurityProfiles.DENY_ALL)).isFalse();
    }

    static Stream<Arguments> activeProfilesWithDefaults() {

        return Stream.of(Arguments.of("Development overrides production defaults", "dev", new String[]{"prod"}),
                         Arguments.of("UAT overrides development defaults", "uat", new String[]{"dev"}),
                         Arguments.of("Stage overrides test defaults", "stage", new String[]{"test"}),
                         Arguments.of("Production overrides Basic Auth defaults", "prod", new String[]{"dev", "local"}),
                         Arguments.of("Production overrides conflicting defaults", "prod", new String[]{"dev", "test", "oauth2-test"}),
                         Arguments.of("Test overrides deployment defaults", "test", new String[]{"prod"}),
                         Arguments.of("JWT test overrides deployment defaults", "oauth2-test", new String[]{"uat", "stage", "prod"}),
                         Arguments.of("Active profile overrides unknown defaults", "uat", new String[]{"monitoring", "unknown"}));
    }

    // ==================================================
    // Validation precedence
    // ==================================================

    @Test
    void unsupportedProfileRejectionTakesPrecedenceOverConflict() {

        var environment = createEnvironment(new String[]{"dev", "prod", "local"}, new String[]{"default"});

        assertThatThrownBy(() -> SecurityProfileValidator.validate(environment)).isInstanceOf(IllegalStateException.class)
                .hasMessage(UNSUPPORTED_PROFILE_MESSAGE + "local");
    }

    @Test
    void validDefaultProfileCannotBypassInvalidActiveProfiles() {

        var environment = createEnvironment(new String[]{"prod", "test"}, new String[]{"uat"});

        assertThatThrownBy(() -> SecurityProfileValidator.validate(environment)).isInstanceOf(IllegalStateException.class)
                .hasMessage(CONFLICTING_PROFILE_MESSAGE + "prod, test");

        assertDenyAllAuthentication(environment);
    }

    @Test
    void validDefaultProfileCannotBypassUnsupportedActiveProfile() {

        var environment = createEnvironment(new String[]{"unknown"}, new String[]{"prod"});

        assertThatThrownBy(() -> SecurityProfileValidator.validate(environment)).isInstanceOf(IllegalStateException.class)
                .hasMessage(UNSUPPORTED_PROFILE_MESSAGE + "unknown");

        assertDenyAllAuthentication(environment);
    }

    @ParameterizedTest
    @ValueSource(strings = {"dev", "uat", "stage", "prod"})
    void acceptsMetadataMigrationWithDeploymentProfile(String profile) {

        var environment = createEnvironment(new String[]{profile, SecurityProfiles.METADATA_MIGRATION}, new String[]{"default"});

        assertThatCode(() -> SecurityProfileValidator.validate(environment)).doesNotThrowAnyException();

        assertThat(matches(environment, SecurityProfiles.BASIC_AUTH)).isEqualTo("dev".equals(profile));

        assertThat(matches(environment, SecurityProfiles.JWT_AUTH)).isEqualTo(!"dev".equals(profile));
    }

    @Test
    void rejectsStandaloneMetadataMigrationProfile() {

        var environment = createEnvironment(new String[]{SecurityProfiles.METADATA_MIGRATION}, new String[]{"default"});

        assertThatThrownBy(() -> SecurityProfileValidator.validate(environment)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Exactly one application profile");
    }

    @ParameterizedTest
    @ValueSource(strings = {"test", "oauth2-test"})
    void rejectsMetadataMigrationWithTestProfile(String profile) {

        var environment = createEnvironment(new String[]{profile, SecurityProfiles.METADATA_MIGRATION}, new String[]{"default"});

        assertThatThrownBy(() -> SecurityProfileValidator.validate(environment)).isInstanceOf(IllegalStateException.class)
                .hasMessage("Metadata migration requires a deployment profile");
    }

    @Test
    void rejectsConflictingDeploymentProfilesWithMetadataMigration() {

        var environment = createEnvironment(new String[]{"dev", "prod", SecurityProfiles.METADATA_MIGRATION}, new String[]{"default"});

        assertThatThrownBy(() -> SecurityProfileValidator.validate(environment)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Exactly one application profile");
    }

    // ==================================================
    // Test support
    // ==================================================

    private static MockEnvironment createEnvironment(String[] activeProfiles,
                                                     String[] defaultProfiles) {

        var environment = new MockEnvironment();

        environment.setActiveProfiles(activeProfiles);
        environment.setDefaultProfiles(defaultProfiles);

        return environment;
    }

    private static boolean matches(MockEnvironment environment,
                                   String expression) {

        return environment.acceptsProfiles(Profiles.of(expression));
    }

    private static void assertDenyAllAuthentication(MockEnvironment environment) {

        assertThat(matches(environment, SecurityProfiles.BASIC_AUTH)).isFalse();

        assertThat(matches(environment, SecurityProfiles.JWT_ENABLED)).isFalse();

        assertThat(matches(environment, SecurityProfiles.TEST_AUTH)).isFalse();

        assertThat(matches(environment, SecurityProfiles.DENY_ALL)).isTrue();
    }
}
