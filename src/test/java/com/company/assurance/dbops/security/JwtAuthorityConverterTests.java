package com.company.assurance.dbops.security;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

import com.company.assurance.dbops.security.oauth2.JwtAuthorityConverter;

import static org.assertj.core.api.Assertions.assertThat;

class JwtAuthorityConverterTests {

    private final JwtAuthorityConverter converter = new JwtAuthorityConverter();

    @Test
    void shouldGrantProjectCreateAuthority() {
        Jwt jwt = createJwt("PROJECT_CREATE");

        assertThat(converter.convert(jwt)).extracting(GrantedAuthority::getAuthority)
                .containsExactly("PROJECT_CREATE");
    }

    @Test
    void shouldGrantDatasourceCatalogManageAuthority() {
        Jwt jwt = createJwt("DATASOURCE_CATALOG_MANAGE");

        assertThat(converter.convert(jwt)).extracting(GrantedAuthority::getAuthority)
                .containsExactly("DATASOURCE_CATALOG_MANAGE");
    }

    @Test
    void shouldGrantMultipleAllowedAuthorities() {
        Jwt jwt = createJwt("PROJECT_CREATE DATASOURCE_CATALOG_MANAGE");

        assertThat(converter.convert(jwt)).extracting(GrantedAuthority::getAuthority)
                .containsExactly("PROJECT_CREATE", "DATASOURCE_CATALOG_MANAGE");
    }

    @Test
    void shouldIgnoreUnknownScopes() {
        Jwt jwt = createJwt("openid PROJECT_CREATE profile UNKNOWN email");

        assertThat(converter.convert(jwt)).extracting(GrantedAuthority::getAuthority)
                .containsExactly("PROJECT_CREATE");
    }

    @Test
    void shouldRemoveDuplicateAuthorities() {
        Jwt jwt = createJwt("PROJECT_CREATE PROJECT_CREATE " + "DATASOURCE_CATALOG_MANAGE " + "DATASOURCE_CATALOG_MANAGE");

        assertThat(converter.convert(jwt)).extracting(GrantedAuthority::getAuthority)
                .containsExactly("PROJECT_CREATE", "DATASOURCE_CATALOG_MANAGE");
    }

    @Test
    void shouldPreserveScopeOrder() {
        Jwt jwt = createJwt("DATASOURCE_CATALOG_MANAGE PROJECT_CREATE");

        assertThat(converter.convert(jwt)).extracting(GrantedAuthority::getAuthority)
                .containsExactly("DATASOURCE_CATALOG_MANAGE", "PROJECT_CREATE");
    }

    @ParameterizedTest
    @ValueSource(strings = {"project_create", "Project_Create", "datasource_catalog_manage", "ROLE_ADMIN", "SCOPE_PROJECT_CREATE", "ADMIN", "SUPER_ADMIN", "*", "openid profile email"})
    void shouldRejectUnapprovedAuthorities(String scope) {
        assertThat(converter.convert(createJwt(scope))).isEmpty();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "   ", "\t", "\n", "\r\n"})
    void shouldRejectMissingOrBlankScopes(String scope) {
        assertThat(converter.convert(createJwt(scope))).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {" PROJECT_CREATE", "PROJECT_CREATE ", "PROJECT_CREATE  DATASOURCE_CATALOG_MANAGE", "PROJECT_CREATE\tDATASOURCE_CATALOG_MANAGE", "PROJECT_CREATE\nDATASOURCE_CATALOG_MANAGE", "PROJECT_CREATE\rDATASOURCE_CATALOG_MANAGE", "PROJECT_CREATE\r\nDATASOURCE_CATALOG_MANAGE", "PROJECT_CREATE \"UNKNOWN\"", "PROJECT_CREATE UNKNOWN\\VALUE", "PROJECT_CREATE \u0000", "PROJECT_CREATE \u00A0UNKNOWN", "PROJECT_CREATE \u007F", "PROJECT_CREATE \u00E9"})
    void shouldRejectMalformedScopeClaims(String scope) {
        assertThat(converter.convert(createJwt(scope))).isEmpty();
    }

    @Test
    void shouldRejectCollectionBasedScopeClaim() {
        Jwt jwt = createJwt(List.of("PROJECT_CREATE", "DATASOURCE_CATALOG_MANAGE"));

        assertThat(converter.convert(jwt)).isEmpty();
    }

    @Test
    void shouldRejectNumericScopeClaim() {
        assertThat(converter.convert(createJwt(123))).isEmpty();
    }

    @Test
    void shouldRejectBooleanScopeClaim() {
        assertThat(converter.convert(createJwt(true))).isEmpty();
    }

    @Test
    void shouldRejectObjectScopeClaim() {
        Jwt jwt = createJwt(Map.of("permission", "PROJECT_CREATE"));

        assertThat(converter.convert(jwt)).isEmpty();
    }

    @Test
    void shouldNotAcceptLegacyAuthoritiesClaim() {
        Jwt jwt = jwtBuilder().claim("authorities", List.of("PROJECT_CREATE"))
                .build();

        assertThat(converter.convert(jwt)).isEmpty();
    }

    @Test
    void shouldNotAcceptScpClaim() {
        Jwt jwt = jwtBuilder().claim("scp", List.of("PROJECT_CREATE"))
                .build();

        assertThat(converter.convert(jwt)).isEmpty();
    }

    @Test
    void shouldNotAcceptRolesClaim() {
        Jwt jwt = jwtBuilder().claim("roles", List.of("PROJECT_CREATE"))
                .build();

        assertThat(converter.convert(jwt)).isEmpty();
    }

    @Test
    void shouldNotMergeAuthoritiesFromDifferentClaims() {
        Jwt jwt = jwtBuilder().claim("scope", "PROJECT_CREATE")
                .claim("authorities", List.of("DATASOURCE_CATALOG_MANAGE"))
                .claim("roles", List.of("DATASOURCE_CATALOG_MANAGE"))
                .claim("scp", List.of("DATASOURCE_CATALOG_MANAGE"))
                .build();

        assertThat(converter.convert(jwt)).extracting(GrantedAuthority::getAuthority)
                .containsExactly("PROJECT_CREATE");
    }

    @Test
    void shouldNotFallbackWhenScopeClaimIsInvalid() {
        Jwt jwt = jwtBuilder().claim("scope", List.of("PROJECT_CREATE"))
                .claim("authorities", List.of("PROJECT_CREATE"))
                .build();

        assertThat(converter.convert(jwt)).isEmpty();
    }

    private static Jwt createJwt(Object scope) {
        Jwt.Builder builder = jwtBuilder();

        if (scope != null) {
            builder.claim("scope", scope);
        }

        return builder.build();
    }

    private static Jwt.Builder jwtBuilder() {
        Instant issuedAt = Instant.parse("2026-01-01T00:00:00Z");

        return Jwt.withTokenValue("test-token")
                .header("alg", "RS256")
                .subject("test-user")
                .issuedAt(issuedAt)
                .expiresAt(issuedAt.plusSeconds(300));
    }
}
