package com.company.assurance.dbops.iam.config;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;

import com.company.assurance.dbops.iam.client.IamAccessTokenManager;
import com.company.assurance.dbops.iam.client.IamTokenEndpointClient;
import com.company.assurance.dbops.iam.exception.IamErrorCode;
import com.company.assurance.dbops.iam.exception.IamException;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

public class IamTokenEndpointClientTests {

    private static final String TOKEN_URI = "https://iam.example.com/oauth2/token";

    private static final String CLIENT_ID = "synthetic-client-id";

    private static final String CLIENT_SECRET = "synthetic-client-secret";

    private static final String ACCESS_TOKEN = "synthetic-access-token";

    private static final String REQUIRED_SCOPE = "internal_user_mgt_view";

    private static final String SENSITIVE_VALUE = "synthetic-sensitive-response-content";

    private MockRestServiceServer server;

    private IamTokenEndpointClient tokenEndpointClient;

    private IamAccessTokenManager tokenManager;

    @BeforeEach
    void setUp() {

        var properties = new IamProperties(URI.create(TOKEN_URI),
                                           URI.create(TOKEN_URI),
                                           URI.create("https://iam.example.com/scim2"),
                                           CLIENT_ID,
                                           CLIENT_SECRET,
                                           "wso2",
                                           Duration.ofSeconds(3),
                                           Duration.ofSeconds(5),
                                           Duration.ofSeconds(30));

        var restClientBuilder = RestClient.builder();

        server = MockRestServiceServer.bindTo(restClientBuilder)
                .build();

        tokenEndpointClient = new IamClientConfiguration().createTokenEndpointClient(properties, restClientBuilder);

        tokenManager = new IamAccessTokenManager(tokenEndpointClient,
                                                 properties);
    }

    @AfterEach
    void verifyRequests() {

        server.verify();
    }

    @Test
    void shouldRequestOnlyAuthorizedScopeUsingClientSecretBasic() {

        expectTokenResponse(200, validTokenResponse());

        var response = tokenEndpointClient.requestToken();

        var token = response.getAccessToken();

        assertAll(() -> assertEquals(ACCESS_TOKEN, token.getTokenValue()),
                  () -> assertEquals(Set.of(REQUIRED_SCOPE), token.getScopes()),
                  () -> assertEquals("Bearer",
                                     token.getTokenType()
                                             .getValue()),
                  () -> assertEquals(Duration.ofSeconds(300), Duration.between(token.getIssuedAt(), token.getExpiresAt())),
                  () -> assertNull(response.getRefreshToken()));
    }

    @Test
    void shouldAcceptValidTokenThroughTokenManager() {

        expectTokenResponse(200, validTokenResponse());

        var token = tokenManager.getAccessToken();

        assertAll(() -> assertEquals(ACCESS_TOKEN, token.value()),
                  () -> assertEquals("AccessToken[REDACTED]", token.toString()),
                  () -> assertFalse(token.toString()
                          .contains(ACCESS_TOKEN)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidScopeResponses")
    void shouldRejectUnauthorizedTokenScope(String description,
                                            String scopeAttribute) {

        var json = tokenJson("\"%s\"".formatted(ACCESS_TOKEN), "\"Bearer\"", "300", scopeAttribute);

        expectTokenResponse(200, json);

        assertSanitizedFailure(IamErrorCode.IAM_AUTHORIZATION_FAILED);
    }

    static Stream<Arguments> invalidScopeResponses() {

        return Stream.of(Arguments.of("Missing scope", ""),
                         Arguments.of("Null scope", ", \"scope\": null"),
                         Arguments.of("Empty scope", ", \"scope\": \"\""),
                         Arguments.of("Whitespace scope", ", \"scope\": \" \""),
                         Arguments.of("Unauthorized create scope", ", \"scope\": \"internal_user_mgt_create\""),
                         Arguments.of("Unauthorized delete scope", ", \"scope\": \"internal_user_mgt_delete\""),
                         Arguments.of("Additional create permission", """
                                                                      , "scope": "internal_user_mgt_view internal_user_mgt_create"
                                                                      """),
                         Arguments.of("Additional list permission", """
                                                                    , "scope": "internal_user_mgt_view internal_user_mgt_list"
                                                                    """),
                         Arguments.of("Incorrect scope case", ", \"scope\": \"INTERNAL_USER_MGT_VIEW\""),
                         Arguments.of("Duplicate scope values", """
                                                                , "scope": "internal_user_mgt_view internal_user_mgt_view"
                                                                """),
                         Arguments.of("Numeric scope", ", \"scope\": 123"),
                         Arguments.of("Array scope", ", \"scope\": [\"internal_user_mgt_view\"]"),
                         Arguments.of("Object scope", ", \"scope\": {}"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidTokenResponses")
    void shouldRejectMalformedTokenResponse(String description,
                                            String json) {

        expectTokenResponse(200, json);

        assertSanitizedFailure(IamErrorCode.IAM_INVALID_RESPONSE);
    }

    static Stream<Arguments> invalidTokenResponses() {

        String scope = requiredScopeAttribute();

        return Stream.of(Arguments.of("Missing access token", """
                                                              {
                                                                  "token_type": "Bearer",
                                                                  "expires_in": 300,
                                                                  "scope": "internal_user_mgt_view"
                                                              }
                                                              """),
                         Arguments.of("Null access token", tokenJson("null", "\"Bearer\"", "300", scope)),
                         Arguments.of("Empty access token", tokenJson("\"\"", "\"Bearer\"", "300", scope)),
                         Arguments.of("Blank access token", tokenJson("\" \"", "\"Bearer\"", "300", scope)),
                         Arguments.of("Numeric access token", tokenJson("123", "\"Bearer\"", "300", scope)),
                         Arguments.of("Null token type", tokenJson("\"token\"", "null", "300", scope)),
                         Arguments.of("Unsupported token type", tokenJson("\"token\"", "\"MAC\"", "300", scope)),
                         Arguments.of("Empty token type", tokenJson("\"token\"", "\"\"", "300", scope)),
                         Arguments.of("Missing expiration", """
                                                            {
                                                                "access_token": "token",
                                                                "token_type": "Bearer",
                                                                "scope": "internal_user_mgt_view"
                                                            }
                                                            """),
                         Arguments.of("Null expiration", tokenJson("\"token\"", "\"Bearer\"", "null", scope)),
                         Arguments.of("Zero expiration", tokenJson("\"token\"", "\"Bearer\"", "0", scope)),
                         Arguments.of("Negative expiration", tokenJson("\"token\"", "\"Bearer\"", "-1", scope)),
                         Arguments.of("Fractional expiration", tokenJson("\"token\"", "\"Bearer\"", "1.5", scope)),
                         Arguments.of("Boolean expiration", tokenJson("\"token\"", "\"Bearer\"", "true", scope)),
                         Arguments.of("Invalid expiration string", tokenJson("\"token\"", "\"Bearer\"", "\"invalid\"", scope)),
                         Arguments.of("Unexpected refresh token", tokenJson("\"token\"", "\"Bearer\"", "300", scope + ", \"refresh_token\": \"unexpected\"")),
                         Arguments.of("Explicitly null refresh token", tokenJson("\"token\"", "\"Bearer\"", "300", scope + ", \"refresh_token\": null")),
                         Arguments.of("Malformed JSON", "{invalid-json"),
                         Arguments.of("Empty response", ""));
    }

    @ParameterizedTest(name = "HTTP {0}: {1}")
    @MethodSource("httpErrorResponses")
    void shouldClassifyHttpErrors(int status,
                                  IamErrorCode expectedCode) {

        expectTokenResponse(status, """
                                    {
                                        "error": "unexpected_error",
                                        "error_description": "%s"
                                    }
                                    """.formatted(SENSITIVE_VALUE));

        assertSanitizedFailure(expectedCode);
    }

    static Stream<Arguments> httpErrorResponses() {

        return Stream.of(Arguments.of(301, IamErrorCode.IAM_INVALID_RESPONSE),
                         Arguments.of(302, IamErrorCode.IAM_INVALID_RESPONSE),
                         Arguments.of(307, IamErrorCode.IAM_INVALID_RESPONSE),
                         Arguments.of(308, IamErrorCode.IAM_INVALID_RESPONSE),
                         Arguments.of(401, IamErrorCode.IAM_AUTHENTICATION_FAILED),
                         Arguments.of(403, IamErrorCode.IAM_AUTHORIZATION_FAILED),
                         Arguments.of(408, IamErrorCode.IAM_SERVICE_TIMEOUT),
                         Arguments.of(429, IamErrorCode.IAM_RATE_LIMITED),
                         Arguments.of(500, IamErrorCode.IAM_SERVICE_UNAVAILABLE),
                         Arguments.of(502, IamErrorCode.IAM_SERVICE_UNAVAILABLE),
                         Arguments.of(503, IamErrorCode.IAM_SERVICE_UNAVAILABLE),
                         Arguments.of(504, IamErrorCode.IAM_SERVICE_TIMEOUT));
    }

    @ParameterizedTest(name = "OAuth2 error: {0}")
    @MethodSource("oauth2ErrorResponses")
    void shouldClassifyOAuth2Errors(String oauth2Error,
                                    IamErrorCode expectedCode) {

        expectTokenResponse(400, """
                                 {
                                     "error": "%s",
                                     "error_description": "%s"
                                 }
                                 """.formatted(oauth2Error, SENSITIVE_VALUE));

        assertSanitizedFailure(expectedCode);
    }

    static Stream<Arguments> oauth2ErrorResponses() {

        return Stream.of(Arguments.of("invalid_client", IamErrorCode.IAM_AUTHENTICATION_FAILED),
                         Arguments.of("unauthorized_client", IamErrorCode.IAM_AUTHORIZATION_FAILED),
                         Arguments.of("invalid_scope", IamErrorCode.IAM_AUTHORIZATION_FAILED),
                         Arguments.of("server_error", IamErrorCode.IAM_SERVICE_UNAVAILABLE),
                         Arguments.of("temporarily_unavailable", IamErrorCode.IAM_SERVICE_UNAVAILABLE),
                         Arguments.of("invalid_request", IamErrorCode.IAM_INVALID_RESPONSE));
    }

    @Test
    void shouldRejectTokenWithInsufficientRemainingLifetime() {

        var json = tokenJson("\"token\"", "\"Bearer\"", "1", requiredScopeAttribute());

        expectTokenResponse(200, json);

        assertSanitizedFailure(IamErrorCode.IAM_INVALID_RESPONSE);
    }

    private void expectTokenResponse(int status,
                                     String body) {

        var expectedForm = new LinkedMultiValueMap<String, String>();

        expectedForm.add("grant_type", "client_credentials");

        expectedForm.add("scope", REQUIRED_SCOPE);

        String basicCredentials = Base64.getEncoder()
                .encodeToString((CLIENT_ID + ":" + CLIENT_SECRET).getBytes(StandardCharsets.UTF_8));

        server.expect(requestTo(TOKEN_URI))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Basic " + basicCredentials))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_FORM_URLENCODED))
                .andExpect(content().formData(expectedForm))
                .andRespond(withStatus(HttpStatusCode.valueOf(status)).contentType(MediaType.APPLICATION_JSON)
                        .body(body));
    }

    private void assertSanitizedFailure(IamErrorCode expectedCode) {

        var exception = assertThrows(IamException.class, () -> tokenManager.getAccessToken());

        assertAll(() -> assertEquals(expectedCode, exception.getCode()),
                  () -> assertNull(exception.getCause()),
                  () -> assertFalse(exception.getMessage()
                          .contains(CLIENT_SECRET)),
                  () -> assertFalse(exception.getMessage()
                          .contains(ACCESS_TOKEN)),
                  () -> assertFalse(exception.getMessage()
                          .contains(SENSITIVE_VALUE)),
                  () -> assertTrue(!exception.getMessage()
                          .isBlank()));
    }

    private static String validTokenResponse() {

        return tokenJson("\"%s\"".formatted(ACCESS_TOKEN), "\"Bearer\"", "300", requiredScopeAttribute());
    }

    private static String requiredScopeAttribute() {

        return ", \"scope\": \"%s\"".formatted(REQUIRED_SCOPE);
    }

    private static String tokenJson(String accessToken,
                                    String tokenType,
                                    String expiresIn,
                                    String additionalAttributes) {

        return """
               {
                   "access_token": %s,
                   "token_type": %s,
                   "expires_in": %s
                   %s
               }
               """.formatted(accessToken, tokenType, expiresIn, additionalAttributes);
    }
}
