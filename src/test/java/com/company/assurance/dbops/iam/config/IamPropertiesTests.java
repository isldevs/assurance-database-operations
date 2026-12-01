package com.company.assurance.dbops.iam.config;

import java.net.URI;
import java.time.Duration;
import java.util.Arrays;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IamPropertiesTests {

    private static final URI ISSUER_URI = URI.create("https://localhost:9443/oauth2/token");

    private static final URI TOKEN_URI = URI.create("https://localhost:9443/oauth2/token");

    private static final URI SCIM_BASE_URI = URI.create("https://localhost:9443/scim2");

    private static final String CLIENT_ID = "synthetic-iam-client-id";

    private static final String CLIENT_SECRET = "synthetic-iam-client-secret";

    private static final String SSL_BUNDLE = "wso2";

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(3);

    private static final Duration READ_TIMEOUT = Duration.ofSeconds(5);

    private static final Duration TOKEN_EXPIRY_SKEW = Duration.ofSeconds(30);

    @Test
    void shouldAcceptValidConfiguration() {

        var properties = validProperties();

        assertAll(() -> assertEquals(ISSUER_URI, properties.issuerUri()),
                  () -> assertEquals(TOKEN_URI, properties.tokenUri()),
                  () -> assertEquals(SCIM_BASE_URI, properties.scimBaseUri()),
                  () -> assertEquals(CLIENT_ID, properties.clientId()),
                  () -> assertEquals(CLIENT_SECRET, properties.clientSecret()),
                  () -> assertEquals(SSL_BUNDLE, properties.sslBundle()),
                  () -> assertEquals(CONNECT_TIMEOUT, properties.connectTimeout()),
                  () -> assertEquals(READ_TIMEOUT, properties.readTimeout()),
                  () -> assertEquals(TOKEN_EXPIRY_SKEW, properties.tokenExpirySkew()));
    }

    @ParameterizedTest(name = "{0}: {1}")
    @MethodSource("invalidHttpsUris")
    void shouldRejectInvalidHttpsUri(Endpoint endpoint,
                                     String description,
                                     URI invalidUri) {

        var exception = assertThrows(IllegalArgumentException.class, () -> propertiesWithUri(endpoint, invalidUri));

        assertAll(() -> assertTrue(exception.getMessage()
                .contains(endpoint.propertyName)),
                  () -> assertFalse(exception.getMessage()
                          .contains(CLIENT_SECRET)));
    }

    static Stream<Arguments> invalidHttpsUris() {

        return Arrays.stream(Endpoint.values())
                .flatMap(endpoint -> Stream.of(Arguments.of(endpoint, "Missing URI", null),
                                               Arguments.of(endpoint, "HTTP endpoint", URI.create("http://localhost:9443/scim2")),
                                               Arguments.of(endpoint, "FTP endpoint", URI.create("ftp://localhost:9443/scim2")),
                                               Arguments.of(endpoint, "Relative URI", URI.create("/scim2")),
                                               Arguments.of(endpoint, "Missing hostname", URI.create("https:/scim2")),
                                               Arguments.of(endpoint, "Opaque URI", URI.create("https:scim2")),
                                               Arguments.of(endpoint, "Embedded credentials", URI.create("https://user:password@localhost:9443/scim2")),
                                               Arguments.of(endpoint, "Query parameters", URI.create("https://localhost:9443/scim2?value=1")),
                                               Arguments.of(endpoint, "URI fragment", URI.create("https://localhost:9443/scim2#fragment")),
                                               Arguments.of(endpoint, "Zero port", URI.create("https://localhost:0/scim2")),
                                               Arguments.of(endpoint, "Port exceeds maximum", URI.create("https://localhost:65536/scim2"))));
    }

    @ParameterizedTest(name = "{0}: {1}")
    @MethodSource("untrustedOrigins")
    void shouldRejectUntrustedEndpointOrigin(Endpoint endpoint,
                                             String description,
                                             URI invalidUri) {

        var exception = assertThrows(IllegalArgumentException.class, () -> propertiesWithUri(endpoint, invalidUri));

        assertEquals(endpoint.propertyName + " must use the trusted IAM origin", exception.getMessage());
    }

    static Stream<Arguments> untrustedOrigins() {

        return Stream.of(Endpoint.TOKEN, Endpoint.SCIM)
                .flatMap(endpoint -> Stream.of(Arguments.of(endpoint, "Different hostname", URI.create("https://untrusted.example:9443/scim2")),
                                               Arguments.of(endpoint, "Different explicit port", URI.create("https://localhost:8443/scim2")),
                                               Arguments.of(endpoint, "Different effective port", URI.create("https://localhost/scim2")),
                                               Arguments.of(endpoint, "Similar but different hostname", URI.create("https://localhost.example:9443/scim2"))));
    }

    @Test
    void shouldRejectIssuerWithDifferentOrigin() {

        assertThrows(IllegalArgumentException.class, () -> propertiesWithUri(Endpoint.ISSUER, URI.create("https://untrusted.example:9443/oauth2/token")));
    }

    @Test
    void shouldAcceptEquivalentDefaultHttpsPorts() {

        var properties = new IamProperties(URI.create("https://iam.example.com/oauth2/token"),
                                           URI.create("https://iam.example.com:443/oauth2/token"),
                                           URI.create("https://iam.example.com/scim2"),
                                           CLIENT_ID,
                                           CLIENT_SECRET,
                                           SSL_BUNDLE,
                                           CONNECT_TIMEOUT,
                                           READ_TIMEOUT,
                                           TOKEN_EXPIRY_SKEW);

        assertEquals(443,
                     properties.tokenUri()
                             .getPort());
    }

    @Test
    void shouldAcceptCaseInsensitiveHostnames() {

        var properties = new IamProperties(URI.create("https://IAM.EXAMPLE.COM/oauth2/token"),
                                           URI.create("https://iam.example.com/oauth2/token"),
                                           URI.create("https://Iam.Example.Com/scim2"),
                                           CLIENT_ID,
                                           CLIENT_SECRET,
                                           SSL_BUNDLE,
                                           CONNECT_TIMEOUT,
                                           READ_TIMEOUT,
                                           TOKEN_EXPIRY_SKEW);

        assertEquals("IAM.EXAMPLE.COM",
                     properties.issuerUri()
                             .getHost());
    }

    @ParameterizedTest(name = "{0}: {1}")
    @MethodSource("invalidTextProperties")
    void shouldRejectInvalidTextProperty(TextProperty property,
                                         String description,
                                         String invalidValue) {

        var exception = assertThrows(IllegalArgumentException.class, () -> propertiesWithText(property, invalidValue));

        assertEquals(property.propertyName + " must not be blank", exception.getMessage());
    }

    static Stream<Arguments> invalidTextProperties() {

        return Arrays.stream(TextProperty.values())
                .flatMap(property -> Stream.of(Arguments.of(property, "Null value", null),
                                               Arguments.of(property, "Empty value", ""),
                                               Arguments.of(property, "Whitespace", " "),
                                               Arguments.of(property, "Tab", "\t"),
                                               Arguments.of(property, "Newline", "\n")));
    }

    @ParameterizedTest(name = "{0}: {1}")
    @MethodSource("invalidDurationProperties")
    void shouldRejectInvalidDuration(DurationProperty property,
                                     String description,
                                     Duration invalidValue) {

        var exception = assertThrows(IllegalArgumentException.class, () -> propertiesWithDuration(property, invalidValue));

        assertTrue(exception.getMessage()
                .contains(property.propertyName));
    }

    static Stream<Arguments> invalidDurationProperties() {

        return Arrays.stream(DurationProperty.values())
                .flatMap(property -> Stream.of(Arguments.of(property, "Missing duration", null),
                                               Arguments.of(property, "Zero duration", Duration.ZERO),
                                               Arguments.of(property, "Negative duration", Duration.ofSeconds(-1)),
                                               Arguments.of(property, "Exceeds maximum by one nanosecond", property.maximum.plusNanos(1)),
                                               Arguments.of(property, "Excessively large duration", Duration.ofDays(1))));
    }

    @ParameterizedTest(name = "{0}: {1}")
    @MethodSource("validDurationBoundaries")
    void shouldAcceptValidDurationBoundary(DurationProperty property,
                                           Duration value) {

        var properties = propertiesWithDuration(property, value);

        var actual = switch (property) {
            case CONNECT_TIMEOUT -> properties.connectTimeout();

            case READ_TIMEOUT -> properties.readTimeout();

            case TOKEN_EXPIRY_SKEW -> properties.tokenExpirySkew();
        };

        assertEquals(value, actual);
    }

    static Stream<Arguments> validDurationBoundaries() {

        return Arrays.stream(DurationProperty.values())
                .flatMap(property -> Stream.of(Arguments.of(property, Duration.ofNanos(1)),
                                               Arguments.of(property, property.maximum.minusNanos(1)),
                                               Arguments.of(property, property.maximum)));
    }

    @Test
    void shouldRedactConfigurationToString() {

        var properties = validProperties();

        String representation = properties.toString();

        assertAll(() -> assertEquals("IamProperties[REDACTED]", representation),
                  () -> assertFalse(representation.contains(CLIENT_ID)),
                  () -> assertFalse(representation.contains(CLIENT_SECRET)),
                  () -> assertFalse(representation.contains(ISSUER_URI.toString())),
                  () -> assertFalse(representation.contains(SCIM_BASE_URI.toString())));
    }

    private static IamProperties validProperties() {

        return new IamProperties(ISSUER_URI,
                                 TOKEN_URI,
                                 SCIM_BASE_URI,
                                 CLIENT_ID,
                                 CLIENT_SECRET,
                                 SSL_BUNDLE,
                                 CONNECT_TIMEOUT,
                                 READ_TIMEOUT,
                                 TOKEN_EXPIRY_SKEW);
    }

    private static IamProperties propertiesWithUri(Endpoint endpoint,
                                                   URI value) {

        return new IamProperties(endpoint == Endpoint.ISSUER
                ? value
                : ISSUER_URI,
                                 endpoint == Endpoint.TOKEN
                                         ? value
                                         : TOKEN_URI,
                                 endpoint == Endpoint.SCIM
                                         ? value
                                         : SCIM_BASE_URI,
                                 CLIENT_ID,
                                 CLIENT_SECRET,
                                 SSL_BUNDLE,
                                 CONNECT_TIMEOUT,
                                 READ_TIMEOUT,
                                 TOKEN_EXPIRY_SKEW);
    }

    private static IamProperties propertiesWithText(TextProperty property,
                                                    String value) {

        return new IamProperties(ISSUER_URI,
                                 TOKEN_URI,
                                 SCIM_BASE_URI,
                                 property == TextProperty.CLIENT_ID
                                         ? value
                                         : CLIENT_ID,
                                 property == TextProperty.CLIENT_SECRET
                                         ? value
                                         : CLIENT_SECRET,
                                 property == TextProperty.SSL_BUNDLE
                                         ? value
                                         : SSL_BUNDLE,
                                 CONNECT_TIMEOUT,
                                 READ_TIMEOUT,
                                 TOKEN_EXPIRY_SKEW);
    }

    private static IamProperties propertiesWithDuration(DurationProperty property,
                                                        Duration value) {

        return new IamProperties(ISSUER_URI,
                                 TOKEN_URI,
                                 SCIM_BASE_URI,
                                 CLIENT_ID,
                                 CLIENT_SECRET,
                                 SSL_BUNDLE,
                                 property == DurationProperty.CONNECT_TIMEOUT
                                         ? value
                                         : CONNECT_TIMEOUT,
                                 property == DurationProperty.READ_TIMEOUT
                                         ? value
                                         : READ_TIMEOUT,
                                 property == DurationProperty.TOKEN_EXPIRY_SKEW
                                         ? value
                                         : TOKEN_EXPIRY_SKEW);
    }

    private enum Endpoint {
        ISSUER("issuer-uri"), TOKEN("token-uri"), SCIM("scim-base-uri");

        private final String propertyName;

        Endpoint(String propertyName) {
            this.propertyName = propertyName;
        }
    }

    private enum TextProperty {
        CLIENT_ID("client-id"), CLIENT_SECRET("client-secret"), SSL_BUNDLE("ssl-bundle");

        private final String propertyName;

        TextProperty(String propertyName) {
            this.propertyName = propertyName;
        }
    }

    private enum DurationProperty {
        CONNECT_TIMEOUT("connect-timeout", Duration.ofSeconds(10)), READ_TIMEOUT("read-timeout", Duration.ofSeconds(
                                                                                                                    15)), TOKEN_EXPIRY_SKEW("token-expiry-skew", Duration
                                                                                                                            .ofSeconds(60));

        private final String propertyName;
        private final Duration maximum;

        DurationProperty(String propertyName,
                         Duration maximum) {

            this.propertyName = propertyName;
            this.maximum = maximum;
        }
    }
}
