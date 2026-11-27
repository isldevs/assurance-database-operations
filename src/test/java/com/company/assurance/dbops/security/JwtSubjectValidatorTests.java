package com.company.assurance.dbops.security;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.oauth2.jwt.Jwt;

import com.company.assurance.dbops.security.oauth2.JwtSubjectValidator;

import static org.assertj.core.api.Assertions.assertThat;

public class JwtSubjectValidatorTests {

    private final JwtSubjectValidator validator = new JwtSubjectValidator();

    @Test
    void validate_validSubject_returnsSuccess() {

        var jwt = createJwt("employee-001");

        assertThat(validator.validate(jwt)
                .hasErrors()).isFalse();
    }

    @Test
    void validate_missingSubject_returnsFailure() {

        var jwt = Jwt.withTokenValue("test-token")
                .header("alg", "RS256")
                .claim("iss", "https://issuer.example.test")
                .build();

        assertThat(validator.validate(jwt)
                .hasErrors()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", " employee-001", "employee-001 ", "employee\t001", "employee\n001"})
    void validate_invalidSubject_returnsFailure(String subject) {

        var jwt = createJwt(subject);

        assertThat(validator.validate(jwt)
                .hasErrors()).isTrue();
    }

    @Test
    void validate_maximumLengthSubject_returnsSuccess() {

        var jwt = createJwt("a".repeat(128));

        assertThat(validator.validate(jwt)
                .hasErrors()).isFalse();
    }

    @Test
    void validate_subjectExceedsMaximumLength_returnsFailure() {

        var jwt = createJwt("a".repeat(129));

        assertThat(validator.validate(jwt)
                .hasErrors()).isTrue();
    }

    @Test
    void validate_nonStringSubject_returnsFailure() {

        var jwt = Jwt.withTokenValue("test-token")
                .header("alg", "RS256")
                .claim("sub", 123)
                .build();

        assertThat(validator.validate(jwt)
                .hasErrors()).isTrue();
    }

    private static Jwt createJwt(String subject) {

        return Jwt.withTokenValue("test-token")
                .header("alg", "RS256")
                .subject(subject)
                .build();
    }
}
