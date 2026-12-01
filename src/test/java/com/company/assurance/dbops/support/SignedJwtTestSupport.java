package com.company.assurance.dbops.support;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.function.Consumer;

import org.junit.jupiter.api.AfterAll;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;

public abstract class SignedJwtTestSupport {

    private static final String TEST_JDBC_URL = "jdbc:h2:mem:dbops_oauth2;" + "MODE=PostgreSQL;" + "DB_CLOSE_DELAY=-1;" + "DB_CLOSE_ON_EXIT=FALSE;" + "DATABASE_TO_LOWER=TRUE;" + "INIT=CREATE DOMAIN IF NOT EXISTS " + "TIMESTAMPTZ AS TIMESTAMP WITH TIME ZONE";

    protected static final String AUDIENCE = "assurance-database-operations";

    protected static final String INVALID_ISSUER = "https://untrusted-issuer.example.test";

    protected static final String INVALID_AUDIENCE = "another-application";

    private static final String TRUSTED_KEY_ID = "trusted-test-key";

    private static final String UNKNOWN_KEY_ID = "unknown-test-key";

    private static final String JWKS_PATH = "/.well-known/jwks.json";

    private static final RSAKey TRUSTED_KEY = generateKey(TRUSTED_KEY_ID);

    private static final RSAKey UNTRUSTED_KEY = generateKey(UNKNOWN_KEY_ID);

    private static final HttpsServer JWKS_SERVER = startJwksServer();

    protected static final String ISSUER = "https://127.0.0.1:" + JWKS_SERVER.getAddress()
            .getPort();

    private static final String JWKS_URI = ISSUER + JWKS_PATH;

    // =========================================================
    // Dynamic OAuth2 configuration
    // =========================================================

    @DynamicPropertySource
    static void configureOAuth2Properties(DynamicPropertyRegistry registry) {

        registry.add("spring.security.oauth2.resourceserver.jwt.issuer-uri", () -> ISSUER);

        registry.add("spring.security.oauth2.resourceserver.jwt.jwk-set-uri", () -> JWKS_URI);

        registry.add("spring.security.oauth2.resourceserver.jwt.audiences[0]", () -> AUDIENCE);
    }

    // =========================================================
    // Dynamic datasource configuration
    // =========================================================

    @DynamicPropertySource
    static void configureDataSourceProperties(DynamicPropertyRegistry registry) {

        registry.add("spring.datasource.url", () -> TEST_JDBC_URL);
        registry.add("spring.datasource.username", () -> "sa");
        registry.add("spring.datasource.password", () -> "");
        registry.add("spring.datasource.driver-class-name", () -> "org.h2.Driver");

        registry.add("spring.datasource.hikari.jdbc-url", () -> TEST_JDBC_URL);
        registry.add("spring.datasource.hikari.driver-class-name", () -> "org.h2.Driver");
        registry.add("spring.datasource.hikari.username", () -> "sa");
        registry.add("spring.datasource.hikari.password", () -> "");

        registry.add("spring.flyway.enabled", () -> true);
        registry.add("spring.flyway.clean-disabled", () -> true);
        registry.add("spring.flyway.locations", () -> "classpath:db/migration");
    }

    // =========================================================
    // Server lifecycle
    // =========================================================

    @AfterAll
    static void stopJwksServer() {

        JWKS_SERVER.stop(0);
    }

    // =========================================================
    // Valid access tokens
    // =========================================================

    protected static String validToken(String subject) {

        return validToken(subject, List.of());
    }

    protected static String validToken(String subject,
                                       List<String> scopes) {

        return signedToken(subject, claims -> {
            if (!scopes.isEmpty()) {
                claims.claim("scope", String.join(" ", scopes));
            }
        });
    }

    protected static String signedToken(String subject,
                                        Consumer<JWTClaimsSet.Builder> customizer) {

        var claims = defaultClaims(subject);

        customizer.accept(claims);

        return sign(claims.build(), TRUSTED_KEY, TRUSTED_KEY_ID);
    }

    // =========================================================
    // Invalid access tokens
    // =========================================================

    protected static String invalidSignatureToken(String subject) {

        // The token references a trusted key ID but is signed
        // using a different private key.
        return sign(defaultClaims(subject).build(), UNTRUSTED_KEY, TRUSTED_KEY_ID);
    }

    protected static String unknownSigningKeyToken(String subject) {

        return sign(defaultClaims(subject).build(), UNTRUSTED_KEY, UNKNOWN_KEY_ID);
    }

    protected static String expiredToken(String subject) {

        Instant now = Instant.now();

        return signedToken(subject,
                           claims -> claims.issueTime(Date.from(now.minusSeconds(600)))
                                   .notBeforeTime(Date.from(now.minusSeconds(600)))
                                   .expirationTime(Date.from(now.minusSeconds(120))));
    }

    protected static String futureToken(String subject) {

        Instant now = Instant.now();

        return signedToken(subject,
                           claims -> claims.notBeforeTime(Date.from(now.plusSeconds(120)))
                                   .expirationTime(Date.from(now.plusSeconds(600))));
    }

    protected static String invalidIssuerToken(String subject) {

        return signedToken(subject, claims -> claims.issuer(INVALID_ISSUER));
    }

    protected static String invalidAudienceToken(String subject) {

        return signedToken(subject, claims -> claims.audience(INVALID_AUDIENCE));
    }

    protected static String missingAudienceToken(String subject) {

        return signedToken(subject, claims -> claims.claim("aud", null));
    }

    protected static String missingExpirationToken(String subject) {

        return signedToken(subject, claims -> claims.claim("exp", null));
    }

    protected static String missingSubjectToken() {

        return signedToken("unused-subject", claims -> claims.claim("sub", null));
    }

    // =========================================================
    // JWT claims and signing
    // =========================================================

    private static JWTClaimsSet.Builder defaultClaims(String subject) {

        Instant now = Instant.now();

        return new JWTClaimsSet.Builder().issuer(ISSUER)
                .subject(subject)
                .audience(AUDIENCE)
                .issueTime(Date.from(now.minusSeconds(5)))
                .notBeforeTime(Date.from(now.minusSeconds(5)))
                .expirationTime(Date.from(now.plusSeconds(300)));
    }

    private static String sign(JWTClaimsSet claims,
                               RSAKey signingKey,
                               String keyId) {

        try {

            var header = new JWSHeader.Builder(JWSAlgorithm.RS256).type(JOSEObjectType.JWT)
                    .keyID(keyId)
                    .build();

            var jwt = new SignedJWT(header,
                                    claims);

            jwt.sign(new RSASSASigner(signingKey));

            return jwt.serialize();

        } catch (JOSEException ex) {

            throw new IllegalStateException("Failed to sign test access token",
                                            ex);
        }
    }

    private static RSAKey generateKey(String keyId) {

        try {

            return new RSAKeyGenerator(2048).keyID(keyId)
                    .keyUse(KeyUse.SIGNATURE)
                    .algorithm(JWSAlgorithm.RS256)
                    .generate();

        } catch (JOSEException ex) {

            throw new IllegalStateException("Failed to generate RSA test key",
                                            ex);
        }
    }

    // =========================================================
    // Local JWKS HTTPS server
    // =========================================================

    private static HttpsServer startJwksServer() {

        try {

            var address = new InetSocketAddress("127.0.0.1",
                                                0);

            var sslContext = TestTlsSupport.createServerSslContext();

            var server = HttpsServer.create(address, 0);

            server.setHttpsConfigurator(new HttpsConfigurator(sslContext));

            server.createContext(JWKS_PATH, SignedJwtTestSupport::handleJwksRequest);

            server.start();

            return server;

        } catch (IOException ex) {

            throw new IllegalStateException("Failed to start local JWKS HTTPS test server",
                                            ex);
        }
    }

    private static void handleJwksRequest(HttpExchange exchange) throws IOException {

        try {

            if (!"GET".equals(exchange.getRequestMethod())) {

                exchange.getResponseHeaders()
                        .set("Allow", "GET");

                exchange.sendResponseHeaders(405, -1);

                return;
            }

            var publicKeySet = new JWKSet(TRUSTED_KEY.toPublicJWK());

            byte[] body = publicKeySet.toString()
                    .getBytes(StandardCharsets.UTF_8);

            exchange.getResponseHeaders()
                    .set("Content-Type", "application/json");

            exchange.getResponseHeaders()
                    .set("Cache-Control", "max-age=60");

            exchange.sendResponseHeaders(200, body.length);

            try (var output = exchange.getResponseBody()) {

                output.write(body);
            }

        } finally {

            exchange.close();
        }
    }
}
