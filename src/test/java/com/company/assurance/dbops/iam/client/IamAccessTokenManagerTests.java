package com.company.assurance.dbops.iam.client;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.endpoint.OAuth2AccessTokenResponse;

import com.company.assurance.dbops.iam.client.IamAccessTokenManager.AccessToken;
import com.company.assurance.dbops.iam.config.IamProperties;
import com.company.assurance.dbops.iam.exception.IamErrorCode;
import com.company.assurance.dbops.iam.exception.IamException;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@Timeout(15)
public class IamAccessTokenManagerTests {

    private static final String TOKEN_A = "synthetic-access-token-a";
    private static final String TOKEN_B = "synthetic-access-token-b";

    private static final String REQUIRED_SCOPE = "internal_user_mgt_view";

    private static final String SENSITIVE_VALUE = "synthetic-sensitive-upstream-content";

    private static final int CONCURRENT_REQUESTS = 8;

    private final AtomicLong clock = new AtomicLong();

    private final IamTokenEndpointClient tokenEndpointClient = mock(IamTokenEndpointClient.class);

    private final IamAccessTokenManager tokenManager = new IamAccessTokenManager(tokenEndpointClient,
                                                                                 properties(),
                                                                                 clock::get);

    @Test
    void shouldAcquireAndReuseCachedAccessToken() {

        when(tokenEndpointClient.requestToken()).thenReturn(tokenResponse(TOKEN_A, 300));

        var first = tokenManager.getAccessToken();
        var second = tokenManager.getAccessToken();
        var third = tokenManager.getAccessToken();

        assertAll(() -> assertEquals(TOKEN_A, first.value()),
                  () -> assertSame(first, second),
                  () -> assertSame(first, third),
                  () -> assertEquals("AccessToken[REDACTED]", first.toString()),
                  () -> assertFalse(first.toString()
                          .contains(TOKEN_A)));

        verify(tokenEndpointClient, times(1)).requestToken();
    }

    @Test
    void shouldRefreshTokenAtExactRenewalBoundary() {

        when(tokenEndpointClient.requestToken()).thenReturn(tokenResponse(TOKEN_A, 300), tokenResponse(TOKEN_B, 300));

        var original = tokenManager.getAccessToken();

        advance(Duration.ofMillis(269_999));

        assertSame(original, tokenManager.getAccessToken());

        advance(Duration.ofMillis(1));

        var refreshed = tokenManager.getAccessToken();

        assertAll(() -> assertEquals(TOKEN_B, refreshed.value()), () -> assertNotSame(original, refreshed));

        verify(tokenEndpointClient, times(2)).requestToken();
    }

    @Test
    void shouldEnforceMaximumLocalCacheLifetime() {

        when(tokenEndpointClient.requestToken()).thenReturn(tokenResponse(TOKEN_A, 3600), tokenResponse(TOKEN_B, 3600));

        var original = tokenManager.getAccessToken();

        advance(Duration.ofMillis(269_999));

        assertSame(original, tokenManager.getAccessToken());

        advance(Duration.ofMillis(1));

        var refreshed = tokenManager.getAccessToken();

        assertEquals(TOKEN_B, refreshed.value());

        verify(tokenEndpointClient, times(2)).requestToken();
    }

    @Test
    void shouldAdaptRenewalBufferForShortLivedToken() {

        when(tokenEndpointClient.requestToken()).thenReturn(tokenResponse(TOKEN_A, 20), tokenResponse(TOKEN_B, 20));

        var original = tokenManager.getAccessToken();

        // 20-second lifetime minus a 6-second safety buffer.
        advance(Duration.ofMillis(13_999));

        assertSame(original, tokenManager.getAccessToken());

        advance(Duration.ofMillis(1));

        var refreshed = tokenManager.getAccessToken();

        assertEquals(TOKEN_B, refreshed.value());

        verify(tokenEndpointClient, times(2)).requestToken();
    }

    @Test
    void shouldAccountForTimeSpentAcquiringAccessToken() {

        when(tokenEndpointClient.requestToken()).thenAnswer(invocation -> {
            advance(Duration.ofSeconds(10));

            return tokenResponse(TOKEN_A, 40);
        })
                .thenReturn(tokenResponse(TOKEN_B, 300));

        var original = tokenManager.getAccessToken();

        // Lifetime: 40s
        // Acquisition time: 10s
        // Remaining lifetime: 30s
        // Adaptive renewal buffer: 7.5s
        // Refresh deadline: 32.5s from request start.

        clock.set(Duration.ofMillis(32_499)
                .toNanos());

        assertSame(original, tokenManager.getAccessToken());

        clock.set(Duration.ofMillis(32_500)
                .toNanos());

        var refreshed = tokenManager.getAccessToken();

        assertEquals(TOKEN_B, refreshed.value());

        verify(tokenEndpointClient, times(2)).requestToken();
    }

    @ParameterizedTest
    @ValueSource(longs = {1, 6})
    void shouldRejectTokenWithInsufficientLifetime(long lifetime) {

        when(tokenEndpointClient.requestToken()).thenReturn(tokenResponse(TOKEN_A, lifetime));

        assertFailure(tokenManager, IamErrorCode.IAM_INVALID_RESPONSE);

        verify(tokenEndpointClient, times(1)).requestToken();
    }

    @Test
    void shouldRejectNullTokenResponse() {

        when(tokenEndpointClient.requestToken()).thenReturn(null);

        assertFailure(tokenManager, IamErrorCode.IAM_INVALID_RESPONSE);

        verify(tokenEndpointClient, times(1)).requestToken();
    }

    @Test
    void shouldInvalidateRejectedCachedToken() {

        when(tokenEndpointClient.requestToken()).thenReturn(tokenResponse(TOKEN_A, 300), tokenResponse(TOKEN_B, 300));

        var rejectedToken = tokenManager.getAccessToken();

        tokenManager.invalidate(rejectedToken);

        var replacement = tokenManager.getAccessToken();

        assertAll(() -> assertEquals(TOKEN_B, replacement.value()), () -> assertNotSame(rejectedToken, replacement));

        verify(tokenEndpointClient, times(2)).requestToken();
    }

    @Test
    void shouldPreserveNewerTokenWhenOlderTokenIsInvalidated() {

        when(tokenEndpointClient.requestToken()).thenReturn(tokenResponse(TOKEN_A, 300), tokenResponse(TOKEN_B, 300));

        var original = tokenManager.getAccessToken();

        advance(Duration.ofSeconds(270));

        var refreshed = tokenManager.getAccessToken();

        // Simulate a delayed HTTP 401 for the original token.
        tokenManager.invalidate(original);

        var current = tokenManager.getAccessToken();

        assertAll(() -> assertEquals(TOKEN_B, current.value()), () -> assertSame(refreshed, current));

        verify(tokenEndpointClient, times(2)).requestToken();
    }

    @Test
    void shouldPreventRepeatedRefreshDuringFailureCooldown() {

        when(tokenEndpointClient.requestToken()).thenThrow(new IamException(IamErrorCode.IAM_SERVICE_UNAVAILABLE))
                .thenReturn(tokenResponse(TOKEN_A, 300));

        assertFailure(tokenManager, IamErrorCode.IAM_SERVICE_UNAVAILABLE);

        advance(Duration.ofMillis(1_999));

        assertFailure(tokenManager, IamErrorCode.IAM_SERVICE_UNAVAILABLE);

        verify(tokenEndpointClient, times(1)).requestToken();

        advance(Duration.ofMillis(1));

        var recovered = tokenManager.getAccessToken();

        assertEquals(TOKEN_A, recovered.value());

        assertSame(recovered, tokenManager.getAccessToken());

        verify(tokenEndpointClient, times(2)).requestToken();
    }

    @Test
    void shouldApplyExtendedCooldownAfterRateLimiting() {

        when(tokenEndpointClient.requestToken()).thenThrow(new IamException(IamErrorCode.IAM_RATE_LIMITED))
                .thenReturn(tokenResponse(TOKEN_A, 300));

        assertFailure(tokenManager, IamErrorCode.IAM_RATE_LIMITED);

        advance(Duration.ofMillis(4_999));

        assertFailure(tokenManager, IamErrorCode.IAM_RATE_LIMITED);

        verify(tokenEndpointClient, times(1)).requestToken();

        advance(Duration.ofMillis(1));

        var recovered = tokenManager.getAccessToken();

        assertEquals(TOKEN_A, recovered.value());

        verify(tokenEndpointClient, times(2)).requestToken();
    }

    @Test
    void shouldPerformSingleRefreshForConcurrentColdCacheRequests() throws Exception {

        var tokens = executeConcurrentRefresh(TOKEN_A);

        var first = tokens.getFirst();

        for (var token : tokens) {

            assertSame(first, token);

            assertEquals(TOKEN_A, token.value());
        }

        verify(tokenEndpointClient, times(1)).requestToken();
    }

    @Test
    void shouldPerformSingleRefreshForConcurrentExpiredCacheRequests() throws Exception {

        when(tokenEndpointClient.requestToken()).thenReturn(tokenResponse(TOKEN_A, 300));

        var original = tokenManager.getAccessToken();

        advance(Duration.ofSeconds(300));

        var tokens = executeConcurrentRefresh(TOKEN_B);

        var refreshed = tokens.getFirst();

        assertNotSame(original, refreshed);

        for (var token : tokens) {

            assertSame(refreshed, token);

            assertEquals(TOKEN_B, token.value());
        }

        verify(tokenEndpointClient, times(2)).requestToken();
    }

    @Test
    void shouldRejectRequestWhenRefreshLockWaitExpires() throws Exception {

        var shortTimeoutManager = new IamAccessTokenManager(tokenEndpointClient,
                                                            properties(Duration.ofMillis(20), Duration.ofMillis(20)),
                                                            clock::get);

        var refreshEntered = new CountDownLatch(1);
        var releaseRefresh = new CountDownLatch(1);

        doAnswer(invocation -> {
            refreshEntered.countDown();

            awaitLatch(releaseRefresh);

            return tokenResponse(TOKEN_A, 300);
        }).when(tokenEndpointClient)
                .requestToken();

        var executor = Executors.newSingleThreadExecutor();

        try {
            Future<AccessToken> owner = executor.submit(shortTimeoutManager::getAccessToken);

            awaitLatch(refreshEntered);

            // The owner continues holding the refresh lock.
            // This caller has a maximum lock wait of 40ms.

            assertFailure(shortTimeoutManager, IamErrorCode.IAM_SERVICE_TIMEOUT);

            verify(tokenEndpointClient, times(1)).requestToken();

            releaseRefresh.countDown();

            var token = owner.get(5, TimeUnit.SECONDS);

            assertEquals(TOKEN_A, token.value());

            assertSame(token, shortTimeoutManager.getAccessToken());

        } finally {

            releaseRefresh.countDown();

            shutdownExecutor(executor);
        }
    }

    @Test
    void shouldPreserveInterruptedStatusWhenAcquiringRefreshLock() {

        Thread.currentThread()
                .interrupt();

        try {
            assertFailure(tokenManager, IamErrorCode.IAM_SERVICE_UNAVAILABLE);

            assertTrue(Thread.currentThread()
                    .isInterrupted());

            verifyNoInteractions(tokenEndpointClient);

        } finally {

            // Clear the interrupt flag so it cannot affect other tests.
            Thread.interrupted();
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("upstreamFailures")
    void shouldClassifyAndSanitizeUpstreamFailures(String description,
                                                   RuntimeException upstreamException,
                                                   IamErrorCode expectedCode) {

        when(tokenEndpointClient.requestToken()).thenThrow(upstreamException);

        var exception = assertFailure(tokenManager, expectedCode);

        assertAll(() -> assertNull(exception.getCause()),
                  () -> assertFalse(exception.getMessage()
                          .contains(SENSITIVE_VALUE)),
                  () -> assertFalse(exception.getMessage()
                          .contains(TOKEN_A)),
                  () -> assertFalse(exception.getMessage()
                          .contains(TOKEN_B)));

        verify(tokenEndpointClient, times(1)).requestToken();
    }

    static Stream<Arguments> upstreamFailures() {

        return Stream.of(Arguments.of("OAuth2 invalid_client", oauth2Failure("invalid_client"), IamErrorCode.IAM_AUTHENTICATION_FAILED),
                         Arguments.of("OAuth2 invalid_scope", oauth2Failure("invalid_scope"), IamErrorCode.IAM_AUTHORIZATION_FAILED),
                         Arguments.of("OAuth2 unauthorized_client", oauth2Failure("unauthorized_client"), IamErrorCode.IAM_AUTHORIZATION_FAILED),
                         Arguments.of("OAuth2 server_error", oauth2Failure("server_error"), IamErrorCode.IAM_SERVICE_UNAVAILABLE),
                         Arguments.of("OAuth2 temporarily_unavailable", oauth2Failure("temporarily_unavailable"), IamErrorCode.IAM_SERVICE_UNAVAILABLE),
                         Arguments.of("OAuth2 invalid_request", oauth2Failure("invalid_request"), IamErrorCode.IAM_INVALID_RESPONSE),
                         Arguments.of("Wrapped HTTP timeout",
                                      new RuntimeException(SENSITIVE_VALUE,
                                                           new HttpTimeoutException(SENSITIVE_VALUE)),
                                      IamErrorCode.IAM_SERVICE_TIMEOUT),
                         Arguments.of("Wrapped connection failure",
                                      new RuntimeException(SENSITIVE_VALUE,
                                                           new IOException(SENSITIVE_VALUE)),
                                      IamErrorCode.IAM_SERVICE_UNAVAILABLE));
    }

    private List<AccessToken> executeConcurrentRefresh(String tokenValue) throws Exception {

        var workersReady = new CountDownLatch(CONCURRENT_REQUESTS);

        var startRequests = new CountDownLatch(1);

        var refreshEntered = new CountDownLatch(1);

        var releaseRefresh = new CountDownLatch(1);

        doAnswer(invocation -> {
            refreshEntered.countDown();

            awaitLatch(releaseRefresh);

            return tokenResponse(tokenValue, 300);
        }).when(tokenEndpointClient)
                .requestToken();

        var executor = Executors.newFixedThreadPool(CONCURRENT_REQUESTS);

        List<Future<AccessToken>> futures = new ArrayList<>();

        try {
            for (int i = 0; i < CONCURRENT_REQUESTS; i++) {

                futures.add(executor.submit(() -> {
                    workersReady.countDown();

                    awaitLatch(startRequests);

                    return tokenManager.getAccessToken();
                }));
            }

            awaitLatch(workersReady);

            startRequests.countDown();

            awaitLatch(refreshEntered);

            releaseRefresh.countDown();

            List<AccessToken> results = new ArrayList<>();

            for (var future : futures) {

                results.add(future.get(5, TimeUnit.SECONDS));
            }

            assertEquals(CONCURRENT_REQUESTS, results.size());

            return results;

        } finally {

            startRequests.countDown();

            releaseRefresh.countDown();

            shutdownExecutor(executor);
        }
    }

    private void advance(Duration duration) {

        clock.addAndGet(duration.toNanos());
    }

    private static void awaitLatch(CountDownLatch latch) throws InterruptedException {

        assertTrue(latch.await(5, TimeUnit.SECONDS), "Timed out waiting for test coordination");
    }

    private static void shutdownExecutor(ExecutorService executor) throws InterruptedException {

        executor.shutdownNow();

        assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS), "Executor did not terminate");
    }

    private static IamException assertFailure(IamAccessTokenManager manager,
                                              IamErrorCode expectedCode) {

        var exception = assertThrows(IamException.class, manager::getAccessToken);

        assertAll(() -> assertEquals(expectedCode, exception.getCode()),
                  () -> assertNull(exception.getCause()),
                  () -> assertFalse(exception.getMessage()
                          .isBlank()));

        return exception;
    }

    private static OAuth2AuthorizationException oauth2Failure(String errorCode) {

        return new OAuth2AuthorizationException(new OAuth2Error(errorCode,
                                                                SENSITIVE_VALUE,
                                                                null));
    }

    private static OAuth2AccessTokenResponse tokenResponse(String tokenValue,
                                                           long expiresIn) {

        return OAuth2AccessTokenResponse.withToken(tokenValue)
                .tokenType(OAuth2AccessToken.TokenType.BEARER)
                .expiresIn(expiresIn)
                .scopes(Set.of(REQUIRED_SCOPE))
                .build();
    }

    private static IamProperties properties() {

        return properties(Duration.ofSeconds(3), Duration.ofSeconds(5));
    }

    private static IamProperties properties(Duration connectTimeout,
                                            Duration readTimeout) {

        return new IamProperties(URI.create("https://iam.example.com/oauth2/token"),
                                 URI.create("https://iam.example.com/oauth2/token"),
                                 URI.create("https://iam.example.com/scim2"),
                                 "synthetic-client-id",
                                 "synthetic-client-secret",
                                 "wso2",
                                 connectTimeout,
                                 readTimeout,
                                 Duration.ofSeconds(30));
    }
}
