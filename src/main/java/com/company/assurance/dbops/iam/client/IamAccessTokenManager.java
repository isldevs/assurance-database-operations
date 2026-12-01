package com.company.assurance.dbops.iam.client;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;

import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import org.springframework.security.oauth2.core.endpoint.OAuth2AccessTokenResponse;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientResponseException;

import com.company.assurance.dbops.iam.config.IamProperties;
import com.company.assurance.dbops.iam.exception.IamErrorCode;
import com.company.assurance.dbops.iam.exception.IamException;

public final class IamAccessTokenManager {

    private static final Duration MAX_CACHE_LIFETIME = Duration.ofMinutes(5);
    private static final Duration FAILURE_COOLDOWN = Duration.ofSeconds(2);
    private static final Duration RATE_LIMIT_COOLDOWN = Duration.ofSeconds(5);
    private static final Duration SAFETY_MARGIN = Duration.ofSeconds(1);

    private final IamTokenEndpointClient tokenEndpointClient;
    private final LongSupplier nanoTime;

    private final long refreshWaitNanos;
    private final long expirySkewNanos;
    private final long minimumValidityNanos;

    private final AtomicReference<AccessToken> cachedToken = new AtomicReference<>();

    private final ReentrantLock refreshLock = new ReentrantLock();

    // Accessed only while holding refreshLock.
    private RefreshFailure refreshFailure;

    public IamAccessTokenManager(IamTokenEndpointClient tokenEndpointClient,
                                 IamProperties properties) {

        this(tokenEndpointClient, properties, System::nanoTime);
    }

    IamAccessTokenManager(IamTokenEndpointClient tokenEndpointClient,
                          IamProperties properties,
                          LongSupplier nanoTime) {

        this.tokenEndpointClient = Objects.requireNonNull(tokenEndpointClient);
        this.nanoTime = Objects.requireNonNull(nanoTime);

        this.refreshWaitNanos = properties.connectTimeout()
                .plus(properties.readTimeout())
                .toNanos();

        this.expirySkewNanos = properties.tokenExpirySkew()
                .toNanos();

        this.minimumValidityNanos = properties.readTimeout()
                .plus(SAFETY_MARGIN)
                .toNanos();
    }

    public AccessToken getAccessToken() {

        var currentToken = cachedToken.get();

        // Fast path: no locking for a usable cached token.
        if (isUsable(currentToken)) {
            return currentToken;
        }

        acquireRefreshLock();

        try {
            // Another caller may have refreshed the token.
            currentToken = cachedToken.get();

            if (isUsable(currentToken)) {
                return currentToken;
            }

            rejectDuringFailureCooldown();

            cachedToken.set(null);

            return refreshAccessToken();

        } finally {
            refreshLock.unlock();
        }
    }

    public void invalidate(AccessToken rejectedToken) {

        Objects.requireNonNull(rejectedToken);

        cachedToken.compareAndSet(rejectedToken, null);
    }

    private boolean isUsable(AccessToken token) {

        return token != null && nanoTime.getAsLong() - token.refreshAtNanos < 0;
    }

    private void acquireRefreshLock() {

        try {
            boolean acquired = refreshLock.tryLock(refreshWaitNanos, TimeUnit.NANOSECONDS);

            if (!acquired) {
                throw new IamException(IamErrorCode.IAM_SERVICE_TIMEOUT);
            }

        } catch (InterruptedException exception) {

            Thread.currentThread()
                    .interrupt();

            throw new IamException(IamErrorCode.IAM_SERVICE_UNAVAILABLE);
        }
    }

    private AccessToken refreshAccessToken() {

        long requestStartedAt = nanoTime.getAsLong();

        try {
            var response = tokenEndpointClient.requestToken();

            var newToken = createAccessToken(response, requestStartedAt);

            cachedToken.set(newToken);
            refreshFailure = null;

            return newToken;

        } catch (RuntimeException exception) {

            var code = classifyFailure(exception);

            long cooldownNanos = code == IamErrorCode.IAM_RATE_LIMITED
                    ? RATE_LIMIT_COOLDOWN.toNanos()
                    : FAILURE_COOLDOWN.toNanos();

            refreshFailure = new RefreshFailure(code,
                                                nanoTime.getAsLong() + cooldownNanos);

            // Never propagate raw upstream exceptions.
            throw new IamException(code);
        }
    }

    private AccessToken createAccessToken(OAuth2AccessTokenResponse response,
                                          long requestStartedAt) {

        if (response == null || response.getAccessToken() == null) {
            throw new IamException(IamErrorCode.IAM_INVALID_RESPONSE);
        }

        var token = response.getAccessToken();

        if (token.getIssuedAt() == null || token.getExpiresAt() == null || token.getTokenValue()
                .isBlank()) {

            throw new IamException(IamErrorCode.IAM_INVALID_RESPONSE);
        }

        var lifetime = Duration.between(token.getIssuedAt(), token.getExpiresAt());

        if (lifetime.isZero() || lifetime.isNegative()) {
            throw new IamException(IamErrorCode.IAM_INVALID_RESPONSE);
        }

        long lifetimeNanos = lifetime.compareTo(MAX_CACHE_LIFETIME) > 0
                ? MAX_CACHE_LIFETIME.toNanos()
                : lifetime.toNanos();

        long elapsedNanos = nanoTime.getAsLong() - requestStartedAt;

        long remainingNanos = lifetimeNanos - elapsedNanos;

        // Adapt to tokens returned with a shorter remaining lifetime.
        long renewalBufferNanos = Math.max(minimumValidityNanos, Math.min(expirySkewNanos, remainingNanos / 4));

        if (remainingNanos <= renewalBufferNanos) {
            throw new IamException(IamErrorCode.IAM_INVALID_RESPONSE);
        }

        long refreshAtNanos = requestStartedAt + lifetimeNanos - renewalBufferNanos;

        return new AccessToken(token.getTokenValue(),
                               refreshAtNanos);
    }

    private void rejectDuringFailureCooldown() {

        if (refreshFailure == null) {
            return;
        }

        if (nanoTime.getAsLong() - refreshFailure.retryAtNanos() < 0) {
            throw new IamException(refreshFailure.code());
        }

        refreshFailure = null;
    }

    private static IamErrorCode classifyFailure(Throwable failure) {

        OAuth2AuthorizationException oauth2Failure = null;
        boolean connectionFailure = false;

        var current = failure;

        // Inspect wrapped exceptions without exposing their messages.
        for (int depth = 0; current != null && depth < 16; depth++) {

            if (current instanceof IamException iamException) {
                return iamException.getCode();
            }

            if (current instanceof HttpTimeoutException || current instanceof SocketTimeoutException) {

                return IamErrorCode.IAM_SERVICE_TIMEOUT;
            }

            if (current instanceof InterruptedException) {

                Thread.currentThread()
                        .interrupt();

                return IamErrorCode.IAM_SERVICE_UNAVAILABLE;
            }

            if (current instanceof RestClientResponseException httpException) {

                return classifyHttpStatus(httpException.getStatusCode()
                        .value());
            }

            if (current instanceof OAuth2AuthorizationException exception) {
                oauth2Failure = exception;
            }

            if (current instanceof ResourceAccessException || current instanceof IOException) {

                connectionFailure = true;
            }

            current = current.getCause();
        }

        if (connectionFailure) {
            return IamErrorCode.IAM_SERVICE_UNAVAILABLE;
        }

        if (oauth2Failure != null) {

            return switch (oauth2Failure.getError()
                    .getErrorCode()) {
                case "invalid_client" -> IamErrorCode.IAM_AUTHENTICATION_FAILED;

                case "unauthorized_client", "invalid_scope" -> IamErrorCode.IAM_AUTHORIZATION_FAILED;

                case "server_error", "temporarily_unavailable" -> IamErrorCode.IAM_SERVICE_UNAVAILABLE;

                default -> IamErrorCode.IAM_INVALID_RESPONSE;
            };
        }

        return IamErrorCode.IAM_INVALID_RESPONSE;
    }

    private static IamErrorCode classifyHttpStatus(int status) {

        return switch (status) {
            case 401 -> IamErrorCode.IAM_AUTHENTICATION_FAILED;

            case 403 -> IamErrorCode.IAM_AUTHORIZATION_FAILED;

            case 408, 504 -> IamErrorCode.IAM_SERVICE_TIMEOUT;

            case 429 -> IamErrorCode.IAM_RATE_LIMITED;

            default -> status >= 500 && status <= 599
                    ? IamErrorCode.IAM_SERVICE_UNAVAILABLE
                    : IamErrorCode.IAM_INVALID_RESPONSE;
        };
    }

    private record RefreshFailure(IamErrorCode code,
                                  long retryAtNanos) {
    }

    public static final class AccessToken {

        private final String value;
        private final long refreshAtNanos;

        private AccessToken(String value,
                            long refreshAtNanos) {

            this.value = value;
            this.refreshAtNanos = refreshAtNanos;
        }

        public String value() {
            return value;
        }

        @Override
        public String toString() {
            return "AccessToken[REDACTED]";
        }
    }
}
