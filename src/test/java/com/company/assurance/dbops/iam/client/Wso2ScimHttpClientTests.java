package com.company.assurance.dbops.iam.client;

import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Flow;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

import com.company.assurance.dbops.iam.client.IamAccessTokenManager.AccessToken;
import com.company.assurance.dbops.iam.config.IamProperties;
import com.company.assurance.dbops.iam.exception.IamErrorCode;
import com.company.assurance.dbops.iam.exception.IamException;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@Timeout(15)
public class Wso2ScimHttpClientTests {

    private static final String USER_ID = "123e4567-e89b-12d3-a456-426614174000";

    private static final String ACCESS_TOKEN = "synthetic-access-token";

    private static final String CLIENT_SECRET = "synthetic-client-secret";

    private static final String SENSITIVE_VALUE = "synthetic-sensitive-response-content";

    private static final String SCIM_BASE_URI = "https://iam.example.com/scim2";

    private static final String SCIM_MEDIA_TYPE = "application/scim+json";

    private static final int MAX_RESPONSE_BYTES = 64 * 1024;

    private static final byte[] VALID_BODY = """
                                             {
                                                 "schemas": [
                                                     "urn:ietf:params:scim:schemas:core:2.0:User"
                                                 ],
                                                 "id": "%s"
                                             }
                                             """.formatted(USER_ID)
            .getBytes(StandardCharsets.UTF_8);

    private final HttpClient httpClient = mock(HttpClient.class);

    private final IamAccessTokenManager tokenManager = mock(IamAccessTokenManager.class);

    private final AccessToken accessToken = mock(AccessToken.class);

    private Wso2ScimHttpClient scimHttpClient;

    @BeforeEach
    void setUp() {

        when(tokenManager.getAccessToken()).thenReturn(accessToken);

        when(accessToken.value()).thenReturn(ACCESS_TOKEN);

        scimHttpClient = new Wso2ScimHttpClient(httpClient,
                                                tokenManager,
                                                properties(SCIM_BASE_URI, Duration.ofSeconds(5)));
    }

    @Test
    void shouldConstructSecureScimUserRequest() {

        stubResponse(200, jsonHeaders(), VALID_BODY);

        var response = scimHttpClient.getUser(USER_ID);

        var requestCaptor = ArgumentCaptor.forClass(HttpRequest.class);

        verify(httpClient).sendAsync(requestCaptor.capture(), any());

        var request = requestCaptor.getValue();

        String requestedAttributes = URLDecoder.decode(request.uri()
                .getRawQuery(), StandardCharsets.UTF_8);

        assertAll(() -> assertEquals(200, response.statusCode()),
                  () -> assertArrayEquals(VALID_BODY, response.body()),
                  () -> assertEquals("GET", request.method()),
                  () -> assertEquals("https",
                                     request.uri()
                                             .getScheme()),
                  () -> assertEquals("iam.example.com",
                                     request.uri()
                                             .getHost()),
                  () -> assertEquals("/scim2/Users/" + USER_ID,
                                     request.uri()
                                             .getPath()),
                  () -> assertEquals(Duration.ofSeconds(5),
                                     request.timeout()
                                             .orElseThrow()),
                  () -> assertEquals("Bearer " + ACCESS_TOKEN,
                                     request.headers()
                                             .firstValue("Authorization")
                                             .orElseThrow()),
                  () -> assertEquals(SCIM_MEDIA_TYPE,
                                     request.headers()
                                             .firstValue("Accept")
                                             .orElseThrow()),
                  () -> assertEquals("identity",
                                     request.headers()
                                             .firstValue("Accept-Encoding")
                                             .orElseThrow()),
                  () -> assertEquals("attributes=id,active," + "urn:scim:wso2:schema:accountDisabled," + "urn:scim:wso2:schema:accountLocked," + "urn:scim:wso2:schema:accountState",
                                     requestedAttributes),
                  () -> assertTrue(request.bodyPublisher()
                          .isEmpty()),
                  () -> assertFalse(response.toString()
                          .contains(USER_ID)));

        verify(tokenManager).getAccessToken();

        verify(tokenManager, never()).invalidate(any());
    }

    @Test
    void shouldReturnScimNotFoundResponseForParserValidation() {

        byte[] body = """
                      {
                          "schemas": [
                              "urn:ietf:params:scim:api:messages:2.0:Error"
                          ],
                          "status": "404",
                          "detail": "User not found"
                      }
                      """.getBytes(StandardCharsets.UTF_8);

        stubResponse(404, jsonHeaders(), body);

        var response = scimHttpClient.getUser(USER_ID);

        assertAll(() -> assertEquals(404, response.statusCode()), () -> assertArrayEquals(body, response.body()));

        verify(tokenManager, never()).invalidate(any());
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "not-a-uuid", "123E4567-E89B-12D3-A456-426614174000", "../Users", USER_ID + "?attributes=emails", USER_ID + "#fragment", USER_ID + "/", USER_ID + "%2F"})
    void shouldRejectInvalidIdentityBeforeNetworkAccess(String invalidUserId) {

        assertFailure(scimHttpClient, invalidUserId, IamErrorCode.INVALID_IAM_USER_ID);

        verifyNoInteractions(httpClient, tokenManager);
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://iam.example.com", "https://iam.example.com/scim2//", "https://iam.example.com/tenant/scim2"})
    void shouldRejectUnsupportedScimBaseUri(String baseUri) {

        assertThrows(IllegalArgumentException.class,
                     () -> new Wso2ScimHttpClient(httpClient,
                                                  tokenManager,
                                                  properties(baseUri, Duration.ofSeconds(5))));

        verifyNoInteractions(httpClient, tokenManager);
    }

    @ParameterizedTest(name = "HTTP {0}: {1}")
    @MethodSource("unexpectedHttpStatuses")
    void shouldClassifyUnexpectedHttpStatus(int status,
                                            IamErrorCode expectedCode) {

        stubResponse(status, jsonHeaders(), SENSITIVE_VALUE.getBytes(StandardCharsets.UTF_8));

        assertFailure(scimHttpClient, USER_ID, expectedCode);

        verify(tokenManager, never()).invalidate(any());

        verify(httpClient).sendAsync(any(HttpRequest.class), any());
    }

    static Stream<Arguments> unexpectedHttpStatuses() {

        return Stream.of(Arguments.of(201, IamErrorCode.IAM_INVALID_RESPONSE),
                         Arguments.of(204, IamErrorCode.IAM_INVALID_RESPONSE),
                         Arguments.of(301, IamErrorCode.IAM_INVALID_RESPONSE),
                         Arguments.of(302, IamErrorCode.IAM_INVALID_RESPONSE),
                         Arguments.of(307, IamErrorCode.IAM_INVALID_RESPONSE),
                         Arguments.of(308, IamErrorCode.IAM_INVALID_RESPONSE),
                         Arguments.of(400, IamErrorCode.IAM_INVALID_RESPONSE),
                         Arguments.of(403, IamErrorCode.IAM_AUTHORIZATION_FAILED),
                         Arguments.of(408, IamErrorCode.IAM_SERVICE_TIMEOUT),
                         Arguments.of(429, IamErrorCode.IAM_RATE_LIMITED),
                         Arguments.of(500, IamErrorCode.IAM_SERVICE_UNAVAILABLE),
                         Arguments.of(502, IamErrorCode.IAM_SERVICE_UNAVAILABLE),
                         Arguments.of(503, IamErrorCode.IAM_SERVICE_UNAVAILABLE),
                         Arguments.of(504, IamErrorCode.IAM_SERVICE_TIMEOUT));
    }

    @Test
    void shouldInvalidateRejectedAccessTokenWithoutRetrying() {

        stubResponse(401, jsonHeaders(), new byte[0]);

        assertFailure(scimHttpClient, USER_ID, IamErrorCode.IAM_AUTHENTICATION_FAILED);

        verify(tokenManager).getAccessToken();

        verify(tokenManager).invalidate(accessToken);

        verify(httpClient).sendAsync(any(HttpRequest.class), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"application/scim+json", "application/json", "application/scim+json; charset=UTF-8"})
    void shouldAcceptSupportedJsonContentType(String contentType) {

        stubResponse(200, Map.of("Content-Type", List.of(contentType)), VALID_BODY);

        var response = scimHttpClient.getUser(USER_ID);

        assertArrayEquals(VALID_BODY, response.body());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidContentTypes")
    void shouldRejectInvalidContentType(String description,
                                        Map<String, List<String>> headers) {

        stubResponse(200, headers, VALID_BODY);

        assertFailure(scimHttpClient, USER_ID, IamErrorCode.IAM_INVALID_RESPONSE);
    }

    static Stream<Arguments> invalidContentTypes() {

        return Stream.of(Arguments.of("Missing Content-Type", Map.of()),
                         Arguments.of("Duplicate Content-Type", Map.of("Content-Type", List.of("application/json", "application/scim+json"))),
                         Arguments.of("HTML response", Map.of("Content-Type", List.of("text/html"))),
                         Arguments.of("Malformed media type", Map.of("Content-Type", List.of("not-a-media-type"))),
                         Arguments.of("Plain text response", Map.of("Content-Type", List.of("text/plain"))));
    }

    @ParameterizedTest
    @ValueSource(strings = {"gzip", "deflate", "br"})
    void shouldRejectUnsupportedContentEncoding(String encoding) {

        stubResponse(200, Map.of("Content-Type", List.of(SCIM_MEDIA_TYPE), "Content-Encoding", List.of(encoding)), VALID_BODY);

        assertFailure(scimHttpClient, USER_ID, IamErrorCode.IAM_INVALID_RESPONSE);
    }

    @Test
    void shouldRejectNullResponseBody() {

        stubResponse(200, jsonHeaders(), null);

        assertFailure(scimHttpClient, USER_ID, IamErrorCode.IAM_INVALID_RESPONSE);
    }

    @Test
    void shouldRejectEmptyResponseBody() {

        stubResponse(200, jsonHeaders(), new byte[0]);

        assertFailure(scimHttpClient, USER_ID, IamErrorCode.IAM_INVALID_RESPONSE);
    }

    @Test
    void shouldRejectOversizedResponseBody() {

        stubResponse(200, jsonHeaders(), new byte[MAX_RESPONSE_BYTES + 1]);

        assertFailure(scimHttpClient, USER_ID, IamErrorCode.IAM_INVALID_RESPONSE);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("transportFailures")
    void shouldClassifyAndSanitizeTransportFailure(String description,
                                                   Throwable upstreamFailure,
                                                   IamErrorCode expectedCode) {

        when(httpClient.<byte[]>sendAsync(any(HttpRequest.class), any())).thenReturn(CompletableFuture.failedFuture(upstreamFailure));

        assertFailure(scimHttpClient, USER_ID, expectedCode);
    }

    static Stream<Arguments> transportFailures() {

        return Stream.of(Arguments.of("HTTP timeout", new HttpTimeoutException(SENSITIVE_VALUE), IamErrorCode.IAM_SERVICE_TIMEOUT),
                         Arguments.of("Connection failure", new IOException(SENSITIVE_VALUE), IamErrorCode.IAM_SERVICE_UNAVAILABLE),
                         Arguments.of("Wrapped HTTP timeout",
                                      new RuntimeException(SENSITIVE_VALUE,
                                                           new HttpTimeoutException(SENSITIVE_VALUE)),
                                      IamErrorCode.IAM_SERVICE_TIMEOUT),
                         Arguments.of("Cancelled HTTP exchange", new CancellationException(SENSITIVE_VALUE), IamErrorCode.IAM_SERVICE_UNAVAILABLE));
    }

    @Test
    void shouldCancelHttpExchangeWhenRequestDeadlineExpires() {

        var shortTimeoutClient = new Wso2ScimHttpClient(httpClient,
                                                        tokenManager,
                                                        properties(SCIM_BASE_URI, Duration.ofMillis(50)));

        var pendingResponse = new CompletableFuture<HttpResponse<byte[]>>();

        when(httpClient.<byte[]>sendAsync(any(HttpRequest.class), any())).thenReturn(pendingResponse);

        assertFailure(shortTimeoutClient, USER_ID, IamErrorCode.IAM_SERVICE_TIMEOUT);

        assertTrue(pendingResponse.isCancelled());

        verify(httpClient).sendAsync(any(HttpRequest.class), any());
    }

    @Test
    void shouldCancelHttpExchangeAndPreserveInterruptedStatus() {

        var pendingResponse = new CompletableFuture<HttpResponse<byte[]>>();

        when(httpClient.<byte[]>sendAsync(any(HttpRequest.class), any())).thenReturn(pendingResponse);

        Thread.currentThread()
                .interrupt();

        try {
            assertFailure(scimHttpClient, USER_ID, IamErrorCode.IAM_SERVICE_UNAVAILABLE);

            assertAll(() -> assertTrue(Thread.currentThread()
                    .isInterrupted()), () -> assertTrue(pendingResponse.isCancelled()));

        } finally {

            Thread.interrupted();
        }
    }

    @Test
    void shouldAcceptResponseAtExactBodySizeLimit() {

        var subscription = mock(Flow.Subscription.class);

        stubStreamingResponse(MAX_RESPONSE_BYTES, subscription);

        var response = scimHttpClient.getUser(USER_ID);

        assertEquals(MAX_RESPONSE_BYTES, response.body().length);

        verify(subscription, never()).cancel();
    }

    @Test
    void shouldCancelStreamingResponseWhenBodyLimitIsExceeded() {

        var subscription = mock(Flow.Subscription.class);

        stubStreamingResponse(MAX_RESPONSE_BYTES + 1, subscription);

        // The JDK limiting subscriber reports an IOException.
        // Current production code translates it into
        // IAM_SERVICE_UNAVAILABLE.

        assertFailure(scimHttpClient, USER_ID, IamErrorCode.IAM_SERVICE_UNAVAILABLE);

        verify(subscription).cancel();
    }

    private void stubStreamingResponse(int bodySize,
                                       Flow.Subscription subscription) {

        doAnswer(invocation -> {
            HttpResponse.BodyHandler<byte[]> handler = invocation.getArgument(1);

            var responseInfo = mock(HttpResponse.ResponseInfo.class);

            when(responseInfo.statusCode()).thenReturn(200);

            when(responseInfo.headers()).thenReturn(HttpHeaders.of(jsonHeaders(),
                                                                   (name,
                                                                    value) -> true));

            var subscriber = handler.apply(responseInfo);

            subscriber.onSubscribe(subscription);

            var result = subscriber.getBody()
                    .toCompletableFuture()
                    .thenApply(body -> mockResponse(200, jsonHeaders(), body));

            int firstChunkSize = MAX_RESPONSE_BYTES / 2;

            subscriber.onNext(List.of(ByteBuffer.allocate(firstChunkSize)));

            subscriber.onNext(List.of(ByteBuffer.allocate(bodySize - firstChunkSize)));

            if (bodySize <= MAX_RESPONSE_BYTES) {

                subscriber.onComplete();
            }

            return result;
        }).when(httpClient)
                .sendAsync(any(HttpRequest.class), any());
    }

    private void stubResponse(int status,
                              Map<String, List<String>> headers,
                              byte[] body) {

        var response = mockResponse(status, headers, body);

        when(httpClient.<byte[]>sendAsync(any(HttpRequest.class), any())).thenReturn(CompletableFuture.completedFuture(response));
    }

    @SuppressWarnings("unchecked")
    private static HttpResponse<byte[]> mockResponse(int status,
                                                     Map<String, List<String>> headers,
                                                     byte[] body) {

        HttpResponse<byte[]> response = mock(HttpResponse.class);

        when(response.statusCode()).thenReturn(status);

        when(response.headers()).thenReturn(HttpHeaders.of(headers,
                                                           (name,
                                                            value) -> true));

        when(response.body()).thenReturn(body);

        return response;
    }

    private static IamException assertFailure(Wso2ScimHttpClient client,
                                              String userId,
                                              IamErrorCode expectedCode) {

        var exception = assertThrows(IamException.class, () -> client.getUser(userId));

        assertAll(() -> assertEquals(expectedCode, exception.getCode()),
                  () -> assertNull(exception.getCause()),
                  () -> assertFalse(exception.getMessage()
                          .contains(ACCESS_TOKEN)),
                  () -> assertFalse(exception.getMessage()
                          .contains(CLIENT_SECRET)),
                  () -> assertFalse(exception.getMessage()
                          .contains(SENSITIVE_VALUE)));

        return exception;
    }

    private static Map<String, List<String>> jsonHeaders() {

        return Map.of("Content-Type", List.of(SCIM_MEDIA_TYPE));
    }

    private static IamProperties properties(String scimBaseUri,
                                            Duration readTimeout) {

        return new IamProperties(URI.create("https://iam.example.com/oauth2/token"),
                                 URI.create("https://iam.example.com/oauth2/token"),
                                 URI.create(scimBaseUri),
                                 "synthetic-client-id",
                                 CLIENT_SECRET,
                                 "wso2",
                                 Duration.ofSeconds(3),
                                 readTimeout,
                                 Duration.ofSeconds(30));
    }
}
