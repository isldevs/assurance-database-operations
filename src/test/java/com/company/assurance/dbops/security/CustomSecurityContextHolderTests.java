package com.company.assurance.dbops.security;

import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CustomSecurityContextHolderTests {

    private final CustomSecurityContextHolder securityContextHolder = new CustomSecurityContextHolder();

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void returnsAuthenticatedPrincipal() {
        authenticate("developer-01");

        assertEquals("developer-01", securityContextHolder.currentUser());
    }

    @Test
    void rejectsMissingAuthentication() {
        assertThrows(IllegalStateException.class, securityContextHolder::currentUser);
    }

    @Test
    void rejectsAnonymousAuthentication() {
        var authentication = new AnonymousAuthenticationToken("test-key",
                                                              "anonymousUser",
                                                              List.of(() -> "ROLE_ANONYMOUS"));

        SecurityContextHolder.getContext()
                .setAuthentication(authentication);

        assertThrows(IllegalStateException.class, securityContextHolder::currentUser);
    }

    @Test
    void rejectsUnauthenticatedPrincipal() {
        var authentication = UsernamePasswordAuthenticationToken.unauthenticated("developer-01", null);

        SecurityContextHolder.getContext()
                .setAuthentication(authentication);

        assertThrows(IllegalStateException.class, securityContextHolder::currentUser);
    }

    @Test
    void rejectsBlankPrincipal() {
        authenticate(" ");

        assertThrows(IllegalStateException.class, securityContextHolder::currentUser);
    }

    @Test
    void rejectsOversizedPrincipal() {
        authenticate("a".repeat(129));

        assertThrows(IllegalStateException.class, securityContextHolder::currentUser);
    }

    @Test
    void preservesCaseSensitiveIdentity() {
        authenticate("Developer-01");

        assertEquals("Developer-01", securityContextHolder.currentUser());
    }

    private static void authenticate(String userId) {
        var authentication = UsernamePasswordAuthenticationToken.authenticated(userId, null, List.of(() -> "ROLE_USER"));

        SecurityContextHolder.getContext()
                .setAuthentication(authentication);
    }
}
