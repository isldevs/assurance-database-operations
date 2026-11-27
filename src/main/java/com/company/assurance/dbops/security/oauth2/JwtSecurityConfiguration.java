package com.company.assurance.dbops.security.oauth2;

import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;

@Configuration(proxyBeanMethods = false)
@Profile("oauth2 & !local & !test")
public class JwtSecurityConfiguration {

    @Bean
    JwtAuthenticationConverter jwtAuthenticationConverter() {

        var converter = new JwtAuthenticationConverter();

        converter.setPrincipalClaimName("sub");
        converter.setJwtGrantedAuthoritiesConverter(new JwtAuthorityConverter());

        return converter;
    }

    @Bean
    JwtDecoder jwtDecoder(@Value("${spring.security.oauth2.resourceserver.jwt.issuer-uri}") String issuer,
                          @Value("${spring.security.oauth2.resourceserver.jwt.audiences[0]}") String audience,
                          @Value("${spring.security.oauth2.resourceserver.jwt.jwk-set-uri}") String jwkSetUri) {

        if (issuer.isBlank() || audience.isBlank() || jwkSetUri.isBlank()) {
            throw new IllegalStateException("JWT issuer, audience and JWK Set URI are required");
        }

        var decoder = NimbusJwtDecoder.withJwkSetUri(jwkSetUri)
                .jwsAlgorithm(SignatureAlgorithm.RS256)
                .build();

        decoder.setJwtValidator(createValidator(issuer, audience));

        return decoder;
    }

    public static OAuth2TokenValidator<Jwt> createValidator(String issuer,
                                                            String audience) {

        OAuth2TokenValidator<Jwt> audienceValidator = jwt -> {
            var audiences = jwt.getAudience();

            if (audiences != null && audiences.contains(audience)) {
                return OAuth2TokenValidatorResult.success();
            }

            return OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token",
                                                                      "Invalid token audience",
                                                                      null));
        };

        OAuth2TokenValidator<Jwt> expirationRequiredValidator = jwt -> {
            if (jwt.getExpiresAt() != null) {
                return OAuth2TokenValidatorResult.success();
            }

            return OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token",
                                                                      "Token expiration is required",
                                                                      null));
        };

        return new DelegatingOAuth2TokenValidator<>(new JwtIssuerValidator(issuer),
                                                    new JwtTimestampValidator(Duration.ofSeconds(30)),
                                                    audienceValidator,
                                                    expirationRequiredValidator,
                                                    new JwtSubjectValidator());
    }
}
