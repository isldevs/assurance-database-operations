package com.company.assurance.dbops.security.oauth2;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.http.client.JdkClientHttpRequestFactory;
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
import org.springframework.web.client.RestTemplate;

import com.company.assurance.dbops.security.SecurityProfiles;

@Configuration(proxyBeanMethods = false)
@Profile(SecurityProfiles.JWT_ENABLED)
public class JwtSecurityConfiguration {

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(3);
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration CLOCK_SKEW = Duration.ofSeconds(30);

    @Bean
    public JwtAuthenticationConverter jwtAuthenticationConverter() {

        var converter = new JwtAuthenticationConverter();

        converter.setPrincipalClaimName("sub");
        converter.setJwtGrantedAuthoritiesConverter(new JwtAuthorityConverter());

        return converter;
    }

    @Bean
    JwtDecoder jwtDecoder(@Value("${spring.security.oauth2.resourceserver.jwt.issuer-uri}") String issuer,
                          @Value("${spring.security.oauth2.resourceserver.jwt.audiences[0]}") String audience,
                          @Value("${spring.security.oauth2.resourceserver.jwt.jwk-set-uri}") String jwkSetUri,
                          @Value("${dbops.security.jwt.ssl-bundle:}") String sslBundleName,
                          SslBundles sslBundles) {

        if (issuer.isBlank() || audience.isBlank() || jwkSetUri.isBlank()) {
            throw new IllegalStateException("JWT issuer, audience and JWK Set URI are required");
        }

        validateHttpsUri(issuer, "JWT issuer URI");
        validateHttpsUri(jwkSetUri, "JWT JWK Set URI");

        var restTemplate = createJwksRestTemplate(sslBundles, sslBundleName);

        var decoder = NimbusJwtDecoder.withJwkSetUri(jwkSetUri)
                .jwsAlgorithm(SignatureAlgorithm.RS256)
                .restOperations(restTemplate)
                .build();

        decoder.setJwtValidator(createValidator(issuer, audience));

        return decoder;
    }

    private static RestTemplate createJwksRestTemplate(SslBundles sslBundles,
                                                       String sslBundleName) {

        var clientBuilder = HttpClient.newBuilder()
                .connectTimeout(CONNECT_TIMEOUT)
                .followRedirects(HttpClient.Redirect.NEVER);

        if (!sslBundleName.isBlank()) {
            var sslBundle = sslBundles.getBundle(sslBundleName);

            clientBuilder.sslContext(sslBundle.createSslContext());
        }

        var requestFactory = new JdkClientHttpRequestFactory(clientBuilder.build());

        requestFactory.setReadTimeout(READ_TIMEOUT);

        return new RestTemplate(requestFactory);
    }

    private static void validateHttpsUri(String value,
                                         String propertyName) {

        final URI uri;

        try {
            uri = URI.create(value);
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException(propertyName + " is invalid");
        }

        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null || uri.getFragment() != null) {

            throw new IllegalStateException(propertyName + " must be a valid HTTPS URI");
        }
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
                                                    new JwtTimestampValidator(CLOCK_SKEW),
                                                    audienceValidator,
                                                    expirationRequiredValidator,
                                                    new JwtSubjectValidator());
    }
}
