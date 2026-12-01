package com.company.assurance.dbops.iam.config;

import java.net.URI;
import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Profile;

@Profile({"uat", "stage", "prod"})
@ConfigurationProperties(prefix = "dbops.iam.wso2")
public record IamProperties(URI issuerUri,
                            URI tokenUri,
                            URI scimBaseUri,
                            String clientId,
                            String clientSecret,
                            String sslBundle,
                            Duration connectTimeout,
                            Duration readTimeout,
                            Duration tokenExpirySkew) {

    private static final Duration MAX_CONNECT_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration MAX_READ_TIMEOUT = Duration.ofSeconds(15);
    private static final Duration MAX_TOKEN_EXPIRY_SKEW = Duration.ofSeconds(60);

    public IamProperties {

        requireHttpsUri(issuerUri, "issuer-uri");
        requireHttpsUri(tokenUri, "token-uri");
        requireHttpsUri(scimBaseUri, "scim-base-uri");

        requireText(clientId, "client-id");
        requireText(clientSecret, "client-secret");
        requireText(sslBundle, "ssl-bundle");

        requireSameOrigin(issuerUri, tokenUri, "token-uri");
        requireSameOrigin(issuerUri, scimBaseUri, "scim-base-uri");

        requireDuration(connectTimeout, MAX_CONNECT_TIMEOUT, "connect-timeout");

        requireDuration(readTimeout, MAX_READ_TIMEOUT, "read-timeout");

        requireDuration(tokenExpirySkew, MAX_TOKEN_EXPIRY_SKEW, "token-expiry-skew");
    }

    private static void requireHttpsUri(URI uri,
                                        String property) {

        if (uri == null || !"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null || uri.getFragment() != null || uri
                .getQuery() != null || uri.getPort() == 0 || uri.getPort() > 65535) {

            throw new IllegalArgumentException(property + " must be a valid HTTPS URI");
        }
    }

    private static void requireText(String value,
                                    String property) {

        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(property + " must not be blank");
        }
    }

    private static void requireSameOrigin(URI trustedIssuer,
                                          URI target,
                                          String property) {

        boolean sameOrigin = trustedIssuer.getHost()
                .equalsIgnoreCase(target.getHost()) && effectivePort(trustedIssuer) == effectivePort(target);

        if (!sameOrigin) {
            throw new IllegalArgumentException(property + " must use the trusted IAM origin");
        }
    }

    private static int effectivePort(URI uri) {

        return uri.getPort() == -1
                ? 443
                : uri.getPort();
    }

    private static void requireDuration(Duration value,
                                        Duration maximum,
                                        String property) {

        if (value == null || value.isZero() || value.isNegative() || value.compareTo(maximum) > 0) {

            throw new IllegalArgumentException(property + " must be positive and must not exceed " + maximum);
        }
    }

    @Override
    public String toString() {
        return "IamProperties[REDACTED]";
    }
}
