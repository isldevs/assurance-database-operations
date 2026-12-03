package com.company.assurance.dbops.catalog;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

import com.company.assurance.dbops.security.oauth2.JwtAuthorityConverter;

import static org.assertj.core.api.Assertions.assertThat;

class ActivityCatalogAuthorityTests {
    private final JwtAuthorityConverter converter = new JwtAuthorityConverter();

    @Test
    void grantsOnlyAllowlistedCatalogScope() {
        assertThat(converter.convert(jwt().claim("scope", "ACTIVITY_CATALOG_MANAGE ACTIVITY_CATALOG_MANAGE UNKNOWN")
                .build())).extracting(GrantedAuthority::getAuthority)
                .containsExactly("ACTIVITY_CATALOG_MANAGE");
    }

    @Test
    void rejectsOtherClaimsAndWrongCase() {
        assertThat(converter.convert(jwt().claim("roles", List.of("ACTIVITY_CATALOG_MANAGE"))
                .build())).isEmpty();
        assertThat(converter.convert(jwt().claim("scope", "activity_catalog_manage")
                .build())).isEmpty();
        assertThat(converter.convert(jwt().claim("scope", "ACTIVITY_CATALOG_MANAGE  PROJECT_CREATE")
                .build())).isEmpty();
    }

    private static Jwt.Builder jwt() {
        return Jwt.withTokenValue("test-token")
                .header("alg", "RS256")
                .subject("test-user")
                .issuedAt(Instant.EPOCH)
                .expiresAt(Instant.EPOCH.plusSeconds(300));
    }
}
