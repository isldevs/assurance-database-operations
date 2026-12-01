package com.company.assurance.dbops.security;

import java.util.List;
import java.util.Set;

import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

public final class SecurityProfileValidator {

    private static final Set<String> DEPLOYMENT_PROFILES = Set.of(SecurityProfiles.DEV, SecurityProfiles.UAT, SecurityProfiles.STAGE, SecurityProfiles.PROD);

    private static final Set<String> TEST_PROFILES = Set.of(SecurityProfiles.TEST, SecurityProfiles.OAUTH2_TEST);

    private SecurityProfileValidator() {
    }

    public static void validate(Environment environment) {

        var activeProfiles = List.of(environment.getActiveProfiles());

        validateActiveProfiles(activeProfiles);
        validateAuthenticationMode(environment);
    }

    private static void validateActiveProfiles(List<String> activeProfiles) {

        if (activeProfiles.isEmpty()) {

            throw new IllegalStateException("An explicit application profile is required: dev, uat, stage or prod");
        }

        var unsupportedProfiles = activeProfiles.stream()
                .filter(profile -> !DEPLOYMENT_PROFILES.contains(profile))
                .filter(profile -> !TEST_PROFILES.contains(profile))
                .filter(profile -> !SecurityProfiles.METADATA_MIGRATION.equals(profile))
                .toList();

        if (!unsupportedProfiles.isEmpty()) {

            throw new IllegalStateException("Unsupported application profiles: " + String.join(", ", unsupportedProfiles));
        }

        var primaryProfiles = activeProfiles.stream()
                .filter(profile -> !SecurityProfiles.METADATA_MIGRATION.equals(profile))
                .toList();

        if (primaryProfiles.size() != 1) {

            throw new IllegalStateException("Exactly one application profile must be active. Found: " + String.join(", ", activeProfiles));
        }

        boolean migrationProfileActive = activeProfiles.contains(SecurityProfiles.METADATA_MIGRATION);

        if (migrationProfileActive && !DEPLOYMENT_PROFILES.contains(primaryProfiles.getFirst())) {

            throw new IllegalStateException("Metadata migration requires a deployment profile");
        }
    }

    private static void validateAuthenticationMode(Environment environment) {

        boolean basicAuthentication = environment.acceptsProfiles(Profiles.of(SecurityProfiles.BASIC_AUTH));

        boolean jwtAuthentication = environment.acceptsProfiles(Profiles.of(SecurityProfiles.JWT_ENABLED));

        boolean testAuthentication = environment.acceptsProfiles(Profiles.of(SecurityProfiles.TEST_AUTH));

        int enabledAuthenticationModes = (basicAuthentication
                ? 1
                : 0) + (jwtAuthentication
                        ? 1
                        : 0) + (testAuthentication
                                ? 1
                                : 0);

        if (enabledAuthenticationModes != 1) {

            throw new IllegalStateException("Exactly one security authentication mode must be enabled");
        }

        if (environment.acceptsProfiles(Profiles.of(SecurityProfiles.DENY_ALL))) {

            throw new IllegalStateException("The active application profile resolves to deny-all security");
        }
    }
}
