package com.company.assurance.dbops.iam.client;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;

import org.springframework.http.MediaType;

import com.company.assurance.dbops.iam.config.IamProperties;
import com.company.assurance.dbops.iam.exception.IamErrorCode;
import com.company.assurance.dbops.iam.exception.IamException;

public final class Wso2ScimHttpClient {

    private static final long MAX_RESPONSE_BYTES = 64L * 1024;

    private static final Pattern USER_ID_PATTERN = Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

    private static final String SCIM_MEDIA_TYPE = "application/scim+json";

    private static final String SYSTEM_SCHEMA = "urn:scim:wso2:schema:";

    private static final String REQUESTED_ATTRIBUTES = String.join(",",
                                                                   "id",
                                                                   "active",
                                                                   SYSTEM_SCHEMA + "accountDisabled",
                                                                   SYSTEM_SCHEMA + "accountLocked",
                                                                   SYSTEM_SCHEMA + "accountState");

    private static final String ATTRIBUTES_QUERY = URLEncoder.encode(REQUESTED_ATTRIBUTES, StandardCharsets.UTF_8);

    private final HttpClient httpClient;
    private final IamAccessTokenManager tokenManager;
    private final String scimBaseUri;
    private final Duration requestTimeout;

    public Wso2ScimHttpClient(HttpClient httpClient,
                              IamAccessTokenManager tokenManager,
                              IamProperties properties) {

        this.httpClient = Objects.requireNonNull(httpClient);
        this.tokenManager = Objects.requireNonNull(tokenManager);
        this.requestTimeout = properties.readTimeout();

        this.scimBaseUri = resolveBaseUri(properties.scimBaseUri());
    }

    public ScimResponse getUser(String userId) {

        validateUserId(userId);

        var uri = createUserUri(userId);

        var accessToken = tokenManager.getAccessToken();

        var request = HttpRequest.newBuilder(uri)
                .timeout(requestTimeout)
                .header("Accept", SCIM_MEDIA_TYPE)
                .header("Accept-Encoding", "identity")
                .header("Authorization", "Bearer " + accessToken.value())
                .GET()
                .build();

        var response = execute(request);

        return switch (response.statusCode()) {
            case 200, 404 -> createScimResponse(response);

            case 401 -> {
                tokenManager.invalidate(accessToken);

                throw new IamException(IamErrorCode.IAM_AUTHENTICATION_FAILED);
            }

            case 403 -> throw new IamException(IamErrorCode.IAM_AUTHORIZATION_FAILED);

            case 408, 504 -> throw new IamException(IamErrorCode.IAM_SERVICE_TIMEOUT);

            case 429 -> throw new IamException(IamErrorCode.IAM_RATE_LIMITED);

            default -> throw new IamException(classifyUnexpectedStatus(response.statusCode()));
        };
    }

    private HttpResponse<byte[]> execute(HttpRequest request) {

        try {
            var future = httpClient.sendAsync(request, Wso2ScimHttpClient::createBodySubscriber);

            try {
                return future.get(requestTimeout.toNanos(), TimeUnit.NANOSECONDS);

            } catch (TimeoutException exception) {

                future.cancel(true);

                throw new IamException(IamErrorCode.IAM_SERVICE_TIMEOUT);

            } catch (InterruptedException exception) {

                future.cancel(true);

                Thread.currentThread()
                        .interrupt();

                throw new IamException(IamErrorCode.IAM_SERVICE_UNAVAILABLE);

            } catch (ExecutionException exception) {

                throw new IamException(classifyTransportFailure(exception));
            }

        } catch (IamException exception) {

            throw exception;

        } catch (CancellationException exception) {

            throw new IamException(IamErrorCode.IAM_SERVICE_UNAVAILABLE);

        } catch (RuntimeException exception) {

            throw new IamException(IamErrorCode.IAM_SERVICE_UNAVAILABLE);
        }
    }

    private static HttpResponse.BodySubscriber<byte[]> createBodySubscriber(HttpResponse.ResponseInfo responseInfo) {

        var status = responseInfo.statusCode();

        HttpResponse.BodySubscriber<byte[]> subscriber = status == 200 || status == 404
                ? HttpResponse.BodySubscribers.ofByteArray()
                : HttpResponse.BodySubscribers.replacing(new byte[0]);

        return HttpResponse.BodySubscribers.limiting(subscriber, MAX_RESPONSE_BYTES);
    }

    private static ScimResponse createScimResponse(HttpResponse<byte[]> response) {

        validateContentType(response);
        validateContentEncoding(response);

        byte[] body = response.body();

        if (body == null || body.length == 0 || body.length > MAX_RESPONSE_BYTES) {

            throw new IamException(IamErrorCode.IAM_INVALID_RESPONSE);
        }

        return new ScimResponse(response.statusCode(),
                                body);
    }

    private static void validateContentType(HttpResponse<?> response) {

        var values = response.headers()
                .allValues("Content-Type");

        if (values.size() != 1) {
            throw new IamException(IamErrorCode.IAM_INVALID_RESPONSE);
        }

        try {
            var mediaType = MediaType.parseMediaType(values.getFirst());

            boolean supported = "application".equalsIgnoreCase(mediaType.getType()) && ("scim+json".equalsIgnoreCase(mediaType.getSubtype()) || "json"
                    .equalsIgnoreCase(mediaType.getSubtype()));

            if (!supported) {
                throw new IamException(IamErrorCode.IAM_INVALID_RESPONSE);
            }

        } catch (IllegalArgumentException exception) {

            throw new IamException(IamErrorCode.IAM_INVALID_RESPONSE);
        }
    }

    private static void validateContentEncoding(HttpResponse<?> response) {

        var encodings = response.headers()
                .allValues("Content-Encoding");

        if (encodings.isEmpty()) {
            return;
        }

        if (encodings.size() != 1 || !"identity".equalsIgnoreCase(encodings.getFirst()
                .strip())) {

            throw new IamException(IamErrorCode.IAM_INVALID_RESPONSE);
        }
    }

    private URI createUserUri(String userId) {

        return URI.create(scimBaseUri + "/Users/" + userId + "?attributes=" + ATTRIBUTES_QUERY);
    }

    private static void validateUserId(String userId) {

        if (userId == null || userId.length() != 36 || !USER_ID_PATTERN.matcher(userId)
                .matches()) {

            throw new IamException(IamErrorCode.INVALID_IAM_USER_ID);
        }
    }

    private static String resolveBaseUri(URI uri) {

        String path = uri.getRawPath();

        if (!"/scim2".equals(path) && !"/scim2/".equals(path)) {

            throw new IllegalArgumentException("scim-base-uri must point to the root SCIM2 endpoint");
        }

        String value = uri.toASCIIString();

        return value.endsWith("/")
                ? value.substring(0, value.length() - 1)
                : value;
    }

    private static IamErrorCode classifyUnexpectedStatus(int status) {

        return status >= 500 && status <= 599
                ? IamErrorCode.IAM_SERVICE_UNAVAILABLE
                : IamErrorCode.IAM_INVALID_RESPONSE;
    }

    private static IamErrorCode classifyTransportFailure(Throwable failure) {

        var current = failure;

        for (int depth = 0; current != null && depth < 16; depth++) {

            if (current instanceof HttpTimeoutException || current instanceof TimeoutException) {

                return IamErrorCode.IAM_SERVICE_TIMEOUT;
            }

            current = current.getCause();
        }

        return IamErrorCode.IAM_SERVICE_UNAVAILABLE;
    }

    public record ScimResponse(int statusCode,
                               byte[] body) {

        @Override
        public String toString() {

            return "ScimResponse[statusCode=" + statusCode + ", body=REDACTED]";
        }
    }
}
