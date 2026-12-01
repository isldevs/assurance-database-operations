package com.company.assurance.dbops.iam.live;

import java.net.URI;
import java.net.http.HttpClient;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.ssl.SslAutoConfiguration;
import org.springframework.boot.context.config.ConfigDataResourceNotFoundException;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import com.company.assurance.dbops.iam.client.IamAccessTokenManager;
import com.company.assurance.dbops.iam.client.IamUserDirectory;
import com.company.assurance.dbops.iam.client.Wso2ScimUserDirectory;
import com.company.assurance.dbops.iam.config.IamClientConfiguration;
import com.company.assurance.dbops.iam.config.IamProperties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

@Timeout(90)
@EnabledIfEnvironmentVariable(named = "DBOPS_IAM_LIVE_TEST", matches = "true")
public class Wso2IamLiveIntegrationTests {

    private static final String KNOWN_USER_ID = "27a57aae-529a-4205-943d-2903b2799508";

    private static final URI EXPECTED_ISSUER = URI.create("https://localhost:9443/oauth2/token");

    private static final URI EXPECTED_TOKEN_URI = URI.create("https://localhost:9443/oauth2/token");

    private static final URI EXPECTED_SCIM_BASE_URI = URI.create("https://localhost:9443/scim2");

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner().withPropertyValues(
                                                                                                             "spring.config.location=classpath:/application.yaml," + "classpath:/application-uat.yml")
            .withInitializer(context -> {
                context.getEnvironment()
                        .setActiveProfiles("uat");

                new ConfigDataApplicationContextInitializer().initialize(context);
            })
            .withConfiguration(AutoConfigurations.of(SslAutoConfiguration.class))
            .withUserConfiguration(IamClientConfiguration.class);

    @Test
    void shouldVerifyLiveWso2DirectoryIntegration() {

        contextRunner.run(context -> {
            if (context.getStartupFailure() != null) {

                var failure = context.getStartupFailure();

                Throwable current = failure;

                for (int depth = 0; current != null && depth < 16; depth++) {

                    if (current instanceof ConfigDataResourceNotFoundException exception) {

                        printSection("IAM CONFIGURATION STARTUP FAILURE");

                        printResult("EXCEPTION",
                                    exception.getClass()
                                            .getSimpleName());

                        printResult("MISSING_RESOURCE", String.valueOf(exception.getResource()));

                        printResult("CONFIG_LOCATION", String.valueOf(exception.getLocation()));

                        printResult("CONFIG_ORIGIN", String.valueOf(exception.getOrigin()));

                        break;
                    }

                    current = current.getCause();
                }

                fail("IAM context startup failed: " + failure.getClass()
                        .getSimpleName());
            }

            printSection("IAM LIVE CONFIGURATION");

            var properties = context.getBean(IamProperties.class);

            // Restrict this live test to the local WSO2 instance.
            assertEquals(EXPECTED_ISSUER, properties.issuerUri());

            assertEquals(EXPECTED_TOKEN_URI, properties.tokenUri());

            assertEquals(EXPECTED_SCIM_BASE_URI, properties.scimBaseUri());

            assertEquals("wso2", properties.sslBundle());

            assertFalse(properties.clientId()
                    .isBlank());

            assertFalse(properties.clientSecret()
                    .isBlank());

            printResult("UAT_CONFIGURATION", "PASS");

            // Verify actual Spring Boot SSL bundle registration.
            var sslBundles = context.getBean(SslBundles.class);

            var sslBundle = sslBundles.getBundle("wso2");

            assertNotNull(sslBundle);

            var httpClient = context.getBean("iamHttpClient", HttpClient.class);

            assertEquals(HttpClient.Redirect.NEVER, httpClient.followRedirects());

            assertEquals("HTTPS",
                         httpClient.sslParameters()
                                 .getEndpointIdentificationAlgorithm());

            printResult("WSO2_SSL_BUNDLE", "PASS");

            var tokenManager = context.getBean(IamAccessTokenManager.class);

            var directory = context.getBean(IamUserDirectory.class);

            assertTrue(directory instanceof Wso2ScimUserDirectory);

            printResult("DIRECTORY_BEAN", "PASS");

            // 1. Acquire a real OAuth2 access token.
            printSection("LIVE OAUTH2 AUTHENTICATION");

            long tokenStartedAt = System.nanoTime();

            var firstToken = tokenManager.getAccessToken();

            assertNotNull(firstToken);

            assertFalse(firstToken.value()
                    .isBlank());

            printResult("OAUTH2_TOKEN_ACQUISITION", "PASS");

            printResult("TOKEN_ACQUISITION_DURATION", elapsedMillis(tokenStartedAt) + "ms");

            // 2. Retrieve an existing IAM identity.
            printSection("LIVE SCIM IDENTITY VERIFICATION");

            long lookupStartedAt = System.nanoTime();

            var knownUser = directory.findById(KNOWN_USER_ID)
                    .orElseThrow(() -> new AssertionError("Known IAM user was not returned"));

            assertEquals(KNOWN_USER_ID, knownUser.id());

            printResult("KNOWN_USER_LOOKUP", "PASS");

            printResult("IDENTITY_MATCH", "PASS");

            printResult("KNOWN_USER_LOOKUP_DURATION", elapsedMillis(lookupStartedAt) + "ms");

            // 3. Verify actual SCIM not-found behavior.
            String unknownUserId = UUID.randomUUID()
                    .toString();

            long unknownLookupStartedAt = System.nanoTime();

            var unknownUser = directory.findById(unknownUserId);

            assertTrue(unknownUser.isEmpty(), "Unknown identity must not resolve to a user");

            printResult("UNKNOWN_USER_LOOKUP", "PASS");

            printResult("UNKNOWN_USER_LOOKUP_DURATION", elapsedMillis(unknownLookupStartedAt) + "ms");

            // 4. Verify cached token reuse.
            printSection("LIVE TOKEN CACHE VERIFICATION");

            var cachedToken = tokenManager.getAccessToken();

            assertSame(firstToken, cachedToken, "Expected the same cached access token");

            printResult("TOKEN_CACHE_REUSE", "PASS");

            // 5. Inspect account status without changing the user.
            printSection("LIVE ACCOUNT STATUS");

            printResult("ACTIVE", displayStatus(knownUser.active()));

            printResult("ACCOUNT_DISABLED", displayStatus(knownUser.accountDisabled()));

            printResult("ACCOUNT_LOCKED", displayStatus(knownUser.accountLocked()));

            printResult("ACCOUNT_STATE",
                        knownUser.accountState() == null
                                ? "UNKNOWN"
                                : "PRESENT");

            // Identity retrieval is not account eligibility approval.
            printResult("ACCOUNT_ELIGIBILITY", "NOT_EVALUATED");

            printSection("IAM LIVE VERIFICATION SUMMARY");

            printResult("CONFIGURATION", "PASS");
            printResult("OAUTH2_AUTHENTICATION", "PASS");
            printResult("KNOWN_IDENTITY", "PASS");
            printResult("UNKNOWN_IDENTITY", "PASS");
            printResult("TOKEN_CACHE_REUSE", "PASS");
            printResult("RESULT", "PASS");
        });
    }

    private static long elapsedMillis(long startedAt) {

        return (System.nanoTime() - startedAt) / 1_000_000;
    }

    private static String displayStatus(Boolean value) {

        return value == null
                ? "UNKNOWN"
                : value.toString();
    }

    private static void printSection(String title) {

        System.out.println("\n========== " + title + " ==========");
    }

    private static void printResult(String name,
                                    String value) {

        System.out.printf("%-35s : %s%n", name, value);
    }
}
