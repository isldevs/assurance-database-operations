package com.company.assurance.dbops.security;

import org.springframework.security.authentication.AuthenticationTrustResolver;
import org.springframework.security.authentication.AuthenticationTrustResolverImpl;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

@Component
public class CustomSecurityContextHolder {

    private final AuthenticationTrustResolver trustResolver = new AuthenticationTrustResolverImpl();

    /*
     * TODO:
     * Ensure the authenticated principal uses the canonical user service identity
     * rather than a mutable username or email address.
     *
     * If multiple service issuers are supported, distinguish identities
     * using the trusted issuer and subject combination.
     */
    public String currentUser() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();

        if (authentication == null
                || !authentication.isAuthenticated()
                || trustResolver.isAnonymous(authentication)) {
            throw new IllegalStateException("Authenticated user is required");
        }

        String userId = authentication.getName();

        if (userId == null || userId.isBlank() || userId.length() > 128) {
            throw new IllegalStateException("Invalid authenticated identity");
        }

        return userId;
    }
}
