package com.company.assurance.dbops.iam.config;

import java.net.URI;
import java.net.http.HttpClient;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.util.stream.Stream;

import javax.net.ssl.SSLContext;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.boot.context.properties.ConfigurationPropertiesBindException;
import org.springframework.boot.ssl.DefaultSslBundleRegistry;
import org.springframework.boot.ssl.NoSuchSslBundleException;
import org.springframework.boot.ssl.SslBundle;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import com.company.assurance.dbops.iam.client.IamAccessTokenManager;
import com.company.assurance.dbops.iam.client.IamTokenEndpointClient;
import com.company.assurance.dbops.iam.client.IamUserDirectory;
import com.company.assurance.dbops.iam.client.Wso2ScimHttpClient;
import com.company.assurance.dbops.iam.client.Wso2ScimUserDirectory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class IamClientConfigurationTests {

    private static final String PREFIX = "dbops.iam.wso2.";

    private static final String ISSUER_URI = "https://iam.example.com/oauth2/token";

    private static final String TOKEN_URI = "https://iam.example.com/oauth2/token";

    private static final String SCIM_BASE_URI = "https://iam.example.com/scim2";

    private static final String CLIENT_ID = "synthetic-client-id";

    private static final String CLIENT_SECRET = "synthetic-client-secret";

    private static final String SSL_BUNDLE_NAME = "wso2";

    private SSLContext sslContext;

    private SslBundle sslBundle;

    private DefaultSslBundleRegistry sslBundleRegistry;

    @BeforeEach
    void setUp() throws GeneralSecurityException {

        sslContext = SSLContext.getInstance("TLS");

        sslContext.init(null, null, null);

        sslBundle = mock(SslBundle.class);

        when(sslBundle.createSslContext()).thenReturn(sslContext);

        sslBundleRegistry = new DefaultSslBundleRegistry();

        sslBundleRegistry.registerBundle(SSL_BUNDLE_NAME, sslBundle);
    }

    @ParameterizedTest
    @ValueSource(strings = {"uat", "stage", "prod"})
    void shouldRegisterSecureIamClientForDeploymentProfile(String profile) {

        configuredRunner(profile).run(context -> {
            assertThat(context).hasNotFailed()
                    .hasSingleBean(IamProperties.class)
                    .hasSingleBean(IamTokenEndpointClient.class)
                    .hasSingleBean(IamAccessTokenManager.class)
                    .hasSingleBean(Wso2ScimHttpClient.class)
                    .hasSingleBean(IamUserDirectory.class)
                    .hasBean("iamHttpClient");

            var properties = context.getBean(IamProperties.class);

            assertThat(properties.issuerUri()).isEqualTo(URI.create(ISSUER_URI));

            assertThat(properties.tokenUri()).isEqualTo(URI.create(TOKEN_URI));

            assertThat(properties.scimBaseUri()).isEqualTo(URI.create(SCIM_BASE_URI));

            assertThat(properties.clientId()).isEqualTo(CLIENT_ID);

            assertThat(properties.clientSecret()).isEqualTo(CLIENT_SECRET);

            assertThat(properties.sslBundle()).isEqualTo(SSL_BUNDLE_NAME);

            assertThat(properties.connectTimeout()).isEqualTo(Duration.ofSeconds(3));

            assertThat(properties.readTimeout()).isEqualTo(Duration.ofSeconds(5));

            assertThat(properties.tokenExpirySkew()).isEqualTo(Duration.ofSeconds(30));

            assertThat(properties.toString()).isEqualTo("IamProperties[REDACTED]")
                    .doesNotContain(CLIENT_ID)
                    .doesNotContain(CLIENT_SECRET);

            var httpClient = context.getBean("iamHttpClient", HttpClient.class);

            assertThat(httpClient.sslContext()).isSameAs(sslContext);

            assertThat(httpClient.connectTimeout()).contains(Duration.ofSeconds(3));

            assertThat(httpClient.followRedirects()).isEqualTo(HttpClient.Redirect.NEVER);

            assertThat(httpClient.version()).isEqualTo(HttpClient.Version.HTTP_1_1);

            var sslParameters = httpClient.sslParameters();

            assertThat(sslParameters.getProtocols()).containsExactlyInAnyOrder("TLSv1.3", "TLSv1.2");

            assertThat(sslParameters.getEndpointIdentificationAlgorithm()).isEqualTo("HTTPS");

            assertThat(context.getBean(IamUserDirectory.class)).isInstanceOf(Wso2ScimUserDirectory.class);
        });

        verify(sslBundle).createSslContext();
    }

    @ParameterizedTest
    @ValueSource(strings = {"dev", "test", "oauth2-test", "local", "default"})
    void shouldNotRegisterWso2ClientOutsideDeploymentProfiles(String profile) {

        // Intentionally omit IAM properties and SSL bundles.
        // Inactive configuration must not require either.

        baseRunner(profile).run(context -> {
            assertThat(context).hasNotFailed()
                    .doesNotHaveBean(IamClientConfiguration.class)
                    .doesNotHaveBean(IamProperties.class)
                    .doesNotHaveBean(IamTokenEndpointClient.class)
                    .doesNotHaveBean(IamAccessTokenManager.class)
                    .doesNotHaveBean(Wso2ScimHttpClient.class)
                    .doesNotHaveBean(IamUserDirectory.class)
                    .doesNotHaveBean("iamHttpClient");
        });
    }

    @ParameterizedTest(name = "Reject invalid property: {0}")
    @MethodSource("invalidProperties")
    void shouldFailStartupForInvalidIamConfiguration(String property,
                                                     String invalidValue) {

        configuredRunner("prod").withPropertyValues(PREFIX + property + "=" + invalidValue)
                .run(context -> {
                    assertThat(context).hasFailed();

                    assertTrue(hasCause(context.getStartupFailure(), ConfigurationPropertiesBindException.class), "Expected IAM configuration binding failure");
                });
    }

    static Stream<Arguments> invalidProperties() {

        return Stream.of(Arguments.of("issuer-uri", "http://iam.example.com/oauth2/token"),
                         Arguments.of("token-uri", "http://iam.example.com/oauth2/token"),
                         Arguments.of("scim-base-uri", "https://untrusted.example.com/scim2"),
                         Arguments.of("client-id", ""),
                         Arguments.of("client-secret", ""),
                         Arguments.of("ssl-bundle", ""),
                         Arguments.of("connect-timeout", "0s"),
                         Arguments.of("read-timeout", "16s"),
                         Arguments.of("token-expiry-skew", "61s"));
    }

    @Test
    void shouldFailStartupWhenNamedSslBundleDoesNotExist() {

        configuredRunner("prod").withPropertyValues(PREFIX + "ssl-bundle=unknown-bundle")
                .run(context -> {
                    assertThat(context).hasFailed();

                    assertTrue(hasCause(context.getStartupFailure(), NoSuchSslBundleException.class), "Expected missing SSL bundle failure");
                });
    }

    @Test
    void shouldFailStartupWhenSslBundlesBeanDoesNotExist() {

        baseRunner("uat").withPropertyValues(validProperties())
                .run(context -> {
                    assertThat(context).hasFailed();

                    assertTrue(hasCause(context.getStartupFailure(), NoSuchBeanDefinitionException.class), "Expected missing SslBundles dependency");
                });
    }

    @Test
    void shouldFailStartupForUnsupportedScimBasePath() {

        configuredRunner("stage").withPropertyValues(PREFIX + "scim-base-uri=" + "https://iam.example.com/tenant/scim2")
                .run(context -> {
                    assertThat(context).hasFailed();

                    assertThat(context.getStartupFailure()).hasRootCauseInstanceOf(IllegalArgumentException.class)
                            .hasRootCauseMessage("scim-base-uri must point to " + "the root SCIM2 endpoint");
                });
    }

    private ApplicationContextRunner configuredRunner(String profile) {

        return baseRunner(profile).withBean(SslBundles.class, () -> sslBundleRegistry)
                .withPropertyValues(validProperties());
    }

    private static ApplicationContextRunner baseRunner(String profile) {

        return new ApplicationContextRunner().withInitializer(context -> context.getEnvironment()
                .setActiveProfiles(profile))
                .withUserConfiguration(IamClientConfiguration.class);
    }

    private static String[] validProperties() {

        return new String[]{PREFIX + "issuer-uri=" + ISSUER_URI, PREFIX + "token-uri=" + TOKEN_URI, PREFIX + "scim-base-uri=" + SCIM_BASE_URI, PREFIX + "client-id=" + CLIENT_ID, PREFIX + "client-secret=" + CLIENT_SECRET, PREFIX + "ssl-bundle=" + SSL_BUNDLE_NAME, PREFIX + "connect-timeout=3s", PREFIX + "read-timeout=5s", PREFIX + "token-expiry-skew=30s"};
    }

    private static boolean hasCause(Throwable failure,
                                    Class<? extends Throwable> expectedType) {

        Throwable current = failure;

        for (int depth = 0; current != null && depth < 32; depth++) {

            if (expectedType.isInstance(current)) {
                return true;
            }

            current = current.getCause();
        }

        return false;
    }
}
