package com.company.assurance.dbops.security.oauth2;

import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;

public final class JwtSubjectValidator implements OAuth2TokenValidator<Jwt> {

    private static final int MAXIMUM_SUBJECT_LENGTH = 128;

    private static final OAuth2Error INVALID_SUBJECT = new OAuth2Error("invalid_token",
                                                                       "Invalid token subject",
                                                                       null);

    @Override
    public OAuth2TokenValidatorResult validate(Jwt jwt) {

        Object claim = jwt.getClaims()
                .get("sub");

        if (!(claim instanceof String subject) || subject.isBlank() || subject.length() > MAXIMUM_SUBJECT_LENGTH || !subject.equals(subject.strip()) || subject
                .codePoints()
                .anyMatch(Character::isISOControl)) {

            return OAuth2TokenValidatorResult.failure(INVALID_SUBJECT);
        }

        return OAuth2TokenValidatorResult.success();
    }
}
