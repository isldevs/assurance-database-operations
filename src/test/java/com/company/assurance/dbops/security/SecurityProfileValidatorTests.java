package com.company.assurance.dbops.security;

import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SecurityProfileValidatorTests {

    private static final String CONFLICTING_PROFILES_MESSAGE = "Conflicting security profiles";

    @ParameterizedTest(name = "{0}")
    @MethodSource("validProfiles")
    void acceptsValidSecurityProfiles(String scenario,
                                      String[] activeProfiles,
                                      String[] defaultProfiles) {

        MockEnvironment environment = createEnvironment(activeProfiles, defaultProfiles);

        assertThatCode(() -> SecurityProfileValidator.validate(environment)).doesNotThrowAnyException();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("conflictingProfiles")
    void rejectsConflictingSecurityProfiles(String scenario,
                                            String[] activeProfiles,
                                            String[] defaultProfiles) {

        MockEnvironment environment = createEnvironment(activeProfiles, defaultProfiles);

        assertThatThrownBy(() -> SecurityProfileValidator.validate(environment)).isInstanceOf(IllegalStateException.class)
                .hasMessage(CONFLICTING_PROFILES_MESSAGE);
    }

    static Stream<Arguments> validProfiles() {

        return Stream.of(Arguments.of("VP01 - No security profile", new String[]{}, new String[]{"default"}),
                         Arguments.of("VP02 - Local only", new String[]{"local"}, new String[]{"default"}),
                         Arguments.of("VP03 - Test only", new String[]{"test"}, new String[]{"default"}),
                         Arguments.of("VP04 - OAuth2 only", new String[]{"oauth2"}, new String[]{"default"}),
                         Arguments.of("VP05 - Auxiliary profile only", new String[]{"oauth2-test"}, new String[]{"default"}),
                         Arguments.of("VP06 - OAuth2 with auxiliary profile", new String[]{"oauth2", "oauth2-test"}, new String[]{"default"}),
                         Arguments.of("VP07 - Unknown deployment profile", new String[]{"production"}, new String[]{"default"}),
                         Arguments.of("VP08 - Default local profile", new String[]{}, new String[]{"local"}),
                         Arguments.of("VP09 - Default test profile", new String[]{}, new String[]{"test"}),
                         Arguments.of("VP10 - Default OAuth2 profile", new String[]{}, new String[]{"oauth2"}),
                         Arguments.of("VP11 - Default OAuth2 with auxiliary profile", new String[]{}, new String[]{"oauth2", "oauth2-test"}),
                         Arguments.of("VP12 - Active profile overrides conflicting defaults", new String[]{"oauth2"}, new String[]{"local", "test"}),
                         Arguments.of("VP13 - Active auxiliary profile overrides defaults", new String[]{"production"}, new String[]{"local", "test"}),
                         Arguments.of("VP14 - Multiple auxiliary profiles", new String[]{"production", "monitoring", "metrics"}, new String[]{"default"}),
                         Arguments.of("VP15 - OAuth2 with deployment profiles", new String[]{"oauth2", "production", "monitoring"}, new String[]{"default"}));
    }

    static Stream<Arguments> conflictingProfiles() {

        return Stream.of(Arguments.of("CP01 - Active local and test", new String[]{"local", "test"}, new String[]{"default"}),
                         Arguments.of("CP02 - Active local and OAuth2", new String[]{"local", "oauth2"}, new String[]{"default"}),
                         Arguments.of("CP03 - Active test and OAuth2", new String[]{"test", "oauth2"}, new String[]{"default"}),
                         Arguments.of("CP04 - All active security profiles", new String[]{"local", "test", "oauth2"}, new String[]{"default"}),
                         Arguments.of("CP05 - Default local and test", new String[]{}, new String[]{"local", "test"}),
                         Arguments.of("CP06 - Default local and OAuth2", new String[]{}, new String[]{"local", "oauth2"}),
                         Arguments.of("CP07 - Default test and OAuth2", new String[]{}, new String[]{"test", "oauth2"}),
                         Arguments.of("CP08 - All default security profiles", new String[]{}, new String[]{"local", "test", "oauth2"}),
                         Arguments.of("CP09 - Conflicting active profiles with auxiliary profile",
                                      new String[]{"local", "oauth2", "production"},
                                      new String[]{"default"}),
                         Arguments.of("CP10 - Conflicting default profiles with auxiliary profile",
                                      new String[]{},
                                      new String[]{"test", "oauth2", "monitoring"}));
    }

    private static MockEnvironment createEnvironment(String[] activeProfiles,
                                                     String[] defaultProfiles) {

        MockEnvironment environment = new MockEnvironment();

        environment.setActiveProfiles(activeProfiles);
        environment.setDefaultProfiles(defaultProfiles);

        return environment;
    }
}
