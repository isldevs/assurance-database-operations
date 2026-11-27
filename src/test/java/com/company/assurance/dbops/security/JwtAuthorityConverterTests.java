package com.company.assurance.dbops.security;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

import com.company.assurance.dbops.security.oauth2.JwtAuthorityConverter;

import static org.assertj.core.api.Assertions.assertThat;

public class JwtAuthorityConverterTests {

    private final JwtAuthorityConverter converter = new JwtAuthorityConverter();

    @Test
    void convert_allowedAuthorities_returnsExpectedAuthorities() {

        var jwt = createJwt(List.of("PROJECT_CREATE", "DATASOURCE_CATALOG_MANAGE"));

        assertThat(converter.convert(jwt)).extracting(GrantedAuthority::getAuthority)
                .containsExactlyInAnyOrder("PROJECT_CREATE", "DATASOURCE_CATALOG_MANAGE");
    }

    @Test
    void convert_projectRoles_doesNotGrantGlobalAuthorities() {

        var jwt = createJwt(List.of("PROJECT_ADMIN", "DBA", "OPERATOR", "VIEWER", "MEMBER_MANAGE"));

        assertThat(converter.convert(jwt)).isEmpty();
    }

    @Test
    void convert_unknownAuthorities_ignoresUnknownValues() {

        var jwt = createJwt(List.of("PROJECT_CREATE", "SUPER_ADMIN", "ROLE_ADMIN"));

        assertThat(converter.convert(jwt)).extracting(GrantedAuthority::getAuthority)
                .containsExactly("PROJECT_CREATE");
    }

    @Test
    void convert_duplicateAuthorities_removesDuplicates() {

        var jwt = createJwt(List.of("PROJECT_CREATE", "PROJECT_CREATE"));

        assertThat(converter.convert(jwt)).extracting(GrantedAuthority::getAuthority)
                .containsExactly("PROJECT_CREATE");
    }

    @Test
    void convert_missingAuthorityClaim_returnsEmptyAuthorities() {

        var jwt = Jwt.withTokenValue("test-token")
                .header("alg", "RS256")
                .subject("employee-001")
                .build();

        assertThat(converter.convert(jwt)).isEmpty();
    }

    @Test
    void convert_invalidClaimType_returnsEmptyAuthorities() {

        var jwt = createJwt("PROJECT_CREATE");

        assertThat(converter.convert(jwt)).isEmpty();
    }

    @Test
    void convert_mixedClaimTypes_returnsEmptyAuthorities() {

        var jwt = createJwt(List.of("PROJECT_CREATE", 123));

        assertThat(converter.convert(jwt)).isEmpty();
    }

    @Test
    void convert_emptyAuthorities_returnsEmptyAuthorities() {

        var jwt = createJwt(List.of());

        assertThat(converter.convert(jwt)).isEmpty();
    }

    @Test
    void convert_incorrectCase_doesNotGrantAuthority() {

        var jwt = createJwt(List.of("project_create", "Project_Create"));

        assertThat(converter.convert(jwt)).isEmpty();
    }

    @Test
    void convert_authoritiesWithWhitespace_doesNotGrantAuthority() {

        var jwt = createJwt(List.of(" PROJECT_CREATE", "PROJECT_CREATE "));

        assertThat(converter.convert(jwt)).isEmpty();
    }

    private static Jwt createJwt(Object authorities) {

        return Jwt.withTokenValue("test-token")
                .header("alg", "RS256")
                .subject("employee-001")
                .claim("authorities", authorities)
                .build();
    }
}
