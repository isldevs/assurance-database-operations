package com.company.assurance.dbops.security;

import java.util.List;

import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

public final class SecurityProfileValidator {

    private static final List<String> SECURITY_PROFILES = List.of("local", "test", "oauth2");

    private SecurityProfileValidator() {
    }

    public static void validate(Environment environment) {

        List<String> effectiveSecurityProfiles = SECURITY_PROFILES.stream()
                .filter(profile -> environment.acceptsProfiles(Profiles.of(profile)))
                .toList();

        if (effectiveSecurityProfiles.size() > 1) {

            throw new IllegalStateException("Conflicting security profiles");
        }
    }
}
