package com.company.assurance.dbops.iam.client;

import java.nio.charset.StandardCharsets;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import com.company.assurance.dbops.iam.exception.IamErrorCode;
import com.company.assurance.dbops.iam.exception.IamException;
import com.company.assurance.dbops.iam.model.IamUser;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class ScimUserResponseParserTests {

    private static final String USER_ID = "27a57aae-529a-4205-943d-2903b2799508";

    private static final String DIFFERENT_USER_ID = "ba7fe3db-44f8-4334-8159-b4c6bba2c709";

    private static final String CORE_SCHEMA = "urn:ietf:params:scim:schemas:core:2.0:User";

    private static final String SYSTEM_SCHEMA = "urn:scim:wso2:schema";

    private static final String ERROR_SCHEMA = "urn:ietf:params:scim:api:messages:2.0:Error";

    private final ScimUserResponseParser parser = new ScimUserResponseParser();

    @Test
    void shouldParseUserWithExplicitAccountStatus() {

        var json = userJson(USER_ID, """
                                     ,
                                     "active": true,
                                     "urn:scim:wso2:schema": {
                                         "accountDisabled": false,
                                         "accountLocked": false,
                                         "accountState": "UNLOCKED"
                                     }
                                     """);

        IamUser user = parseUser(json);

        assertAll(() -> assertEquals(USER_ID, user.id()),
                  () -> assertEquals(Boolean.TRUE, user.active()),
                  () -> assertEquals(Boolean.FALSE, user.accountDisabled()),
                  () -> assertEquals(Boolean.FALSE, user.accountLocked()),
                  () -> assertEquals("UNLOCKED", user.accountState()));
    }

    @Test
    void shouldPreserveExplicitDisabledAccountStatus() {

        var json = userJson(USER_ID, """
                                     ,
                                     "active": false,
                                     "urn:scim:wso2:schema": {
                                         "accountDisabled": true,
                                         "accountLocked": false
                                     }
                                     """);

        var user = parseUser(json);

        assertAll(() -> assertEquals(Boolean.FALSE, user.active()),
                  () -> assertEquals(Boolean.TRUE, user.accountDisabled()),
                  () -> assertEquals(Boolean.FALSE, user.accountLocked()));
    }

    @Test
    void shouldPreserveExplicitLockedAccountStatus() {

        var json = userJson(USER_ID, """
                                     ,
                                     "urn:scim:wso2:schema": {
                                         "accountLocked": true
                                     }
                                     """);

        var user = parseUser(json);

        assertEquals(Boolean.TRUE, user.accountLocked());
    }

    @Test
    void shouldPreserveMissingAccountStatusAsUnknown() {

        var user = parseUser(userJson(USER_ID, ""));

        assertAll(() -> assertEquals(USER_ID, user.id()),
                  () -> assertNull(user.active()),
                  () -> assertNull(user.accountDisabled()),
                  () -> assertNull(user.accountLocked()),
                  () -> assertNull(user.accountState()));
    }

    @Test
    void shouldPreserveExplicitNullAccountStatusAsUnknown() {

        var json = userJson(USER_ID, """
                                     ,
                                     "active": null,
                                     "urn:scim:wso2:schema": {
                                         "accountDisabled": null,
                                         "accountLocked": null,
                                         "accountState": null
                                     }
                                     """);

        var user = parseUser(json);

        assertAll(() -> assertNull(user.active()),
                  () -> assertNull(user.accountDisabled()),
                  () -> assertNull(user.accountLocked()),
                  () -> assertNull(user.accountState()));
    }

    @Test
    void shouldPreserveUnrecognizedAccountState() {

        var json = userJson(USER_ID, """
                                     ,
                                     "urn:scim:wso2:schema": {
                                         "accountState": "UNKNOWN_STATE"
                                     }
                                     """);

        var user = parseUser(json);

        assertEquals("UNKNOWN_STATE", user.accountState());
    }

    @Test
    void shouldIgnoreUnrelatedProfileAttributes() {

        var json = userJson(USER_ID, """
                                     ,
                                     "userName": "synthetic-user",
                                     "emails": [
                                         {
                                             "value": "synthetic@example.com"
                                         }
                                     ],
                                     "meta": {
                                         "resourceType": "User"
                                     }
                                     """);

        var user = parseUser(json);

        assertAll(() -> assertEquals(USER_ID, user.id()),
                  () -> assertNull(user.active()),
                  () -> assertNull(user.accountDisabled()),
                  () -> assertNull(user.accountLocked()));
    }

    @Test
    void shouldReadCaseInsensitiveAttributeNames() {

        var json = userJson(USER_ID, """
                                     ,
                                     "ACTIVE": true,
                                     "urn:scim:wso2:schema": {
                                         "ACCOUNTDISABLED": false,
                                         "ACCOUNTLOCKED": false
                                     }
                                     """);

        var user = parseUser(json);

        assertAll(() -> assertEquals(Boolean.TRUE, user.active()),
                  () -> assertEquals(Boolean.FALSE, user.accountDisabled()),
                  () -> assertEquals(Boolean.FALSE, user.accountLocked()));
    }

    @Test
    void shouldRejectReturnedIdentityMismatch() {

        var response = response(200, userJson(DIFFERENT_USER_ID, ""));

        assertError(IamErrorCode.IAM_IDENTITY_MISMATCH, USER_ID, response);
    }

    @Test
    void shouldRejectIdentityWithDifferentLetterCase() {

        var response = response(200, userJson(USER_ID.toUpperCase(java.util.Locale.ROOT), ""));

        assertError(IamErrorCode.IAM_IDENTITY_MISMATCH, USER_ID, response);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t", "\n"})
    void shouldRejectMissingRequestedIdentity(String requestedUserId) {

        assertError(IamErrorCode.INVALID_IAM_USER_ID, requestedUserId, response(200, userJson(USER_ID, "")));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidUserResponses")
    void shouldRejectInvalidUserResponse(String description,
                                         String json) {

        assertError(IamErrorCode.IAM_INVALID_RESPONSE, USER_ID, response(200, json));
    }

    static Stream<Arguments> invalidUserResponses() {

        return Stream.of(Arguments.of("Malformed JSON", "{invalid-json"),
                         Arguments.of("JSON null", "null"),
                         Arguments.of("JSON array", "[]"),
                         Arguments.of("JSON scalar", "true"),
                         Arguments.of("Missing schemas", """
                                                         {"id": "%s"}
                                                         """.formatted(USER_ID)),
                         Arguments.of("Empty schemas", """
                                                       {"schemas": [], "id": "%s"}
                                                       """.formatted(USER_ID)),
                         Arguments.of("Schemas must be an array", """
                                                                  {"schemas": "%s", "id": "%s"}
                                                                  """.formatted(CORE_SCHEMA, USER_ID)),
                         Arguments.of("Missing core User schema", """
                                                                  {"schemas": ["%s"], "id": "%s"}
                                                                  """.formatted(SYSTEM_SCHEMA, USER_ID)),
                         Arguments.of("Duplicate schema", """
                                                          {
                                                              "schemas": ["%s", "%s"],
                                                              "id": "%s"
                                                          }
                                                          """.formatted(CORE_SCHEMA, CORE_SCHEMA, USER_ID)),
                         Arguments.of("Non-string schema", """
                                                           {
                                                               "schemas": [123],
                                                               "id": "%s"
                                                           }
                                                           """.formatted(USER_ID)),
                         Arguments.of("Unexpected SCIM error schema", """
                                                                      {
                                                                          "schemas": ["%s", "%s"],
                                                                          "id": "%s"
                                                                      }
                                                                      """.formatted(CORE_SCHEMA, ERROR_SCHEMA, USER_ID)),
                         Arguments.of("Missing identity", """
                                                          {"schemas": ["%s"]}
                                                          """.formatted(CORE_SCHEMA)),
                         Arguments.of("Null identity", """
                                                       {"schemas": ["%s"], "id": null}
                                                       """.formatted(CORE_SCHEMA)),
                         Arguments.of("Numeric identity", """
                                                          {"schemas": ["%s"], "id": 123}
                                                          """.formatted(CORE_SCHEMA)),
                         Arguments.of("Blank identity", userJson(" ", "")),
                         Arguments.of("Identity contains surrounding whitespace", userJson(" " + USER_ID, "")),
                         Arguments.of("Duplicate identity attribute", userJson(USER_ID, """
                                                                                        , "id": "%s"
                                                                                        """.formatted(DIFFERENT_USER_ID))),
                         Arguments.of("Case-insensitive duplicate identity", userJson(USER_ID, """
                                                                                               , "ID": "%s"
                                                                                               """.formatted(DIFFERENT_USER_ID))),
                         Arguments.of("Duplicate active attribute", userJson(USER_ID, """
                                                                                      , "active": true, "active": false
                                                                                      """)),
                         Arguments.of("Case-insensitive duplicate active", userJson(USER_ID, """
                                                                                             , "active": true, "ACTIVE": false
                                                                                             """)),
                         Arguments.of("String active attribute", userJson(USER_ID, """
                                                                                   , "active": "true"
                                                                                   """)),
                         Arguments.of("Numeric active attribute", userJson(USER_ID, """
                                                                                    , "active": 1
                                                                                    """)),
                         Arguments.of("Object active attribute", userJson(USER_ID, """
                                                                                   , "active": {}
                                                                                   """)),
                         Arguments.of("Array active attribute", userJson(USER_ID, """
                                                                                  , "active": []
                                                                                  """)),
                         Arguments.of("String accountDisabled attribute", userJson(USER_ID, systemAttributes("""
                                                                                                             "accountDisabled": "false"
                                                                                                             """))),
                         Arguments.of("String accountLocked attribute", userJson(USER_ID, systemAttributes("""
                                                                                                           "accountLocked": "false"
                                                                                                           """))),
                         Arguments.of("Duplicate accountDisabled attribute", userJson(USER_ID, systemAttributes("""
                                                                                                                "accountDisabled": false,
                                                                                                                "accountDisabled": true
                                                                                                                """))),
                         Arguments.of("Case-insensitive duplicate accountLocked", userJson(USER_ID, systemAttributes("""
                                                                                                                     "accountLocked": false,
                                                                                                                     "ACCOUNTLOCKED": true
                                                                                                                     """))),
                         Arguments.of("Invalid accountState type", userJson(USER_ID, systemAttributes("""
                                                                                                      "accountState": true
                                                                                                      """))),
                         Arguments.of("Blank accountState", userJson(USER_ID, systemAttributes("""
                                                                                               "accountState": " "
                                                                                               """))),
                         Arguments.of("Oversized accountState", userJson(USER_ID, systemAttributes("""
                                                                                                   "accountState": "%s"
                                                                                                   """.formatted("A".repeat(129))))),
                         Arguments.of("Null system extension", userJson(USER_ID, """
                                                                                 , "urn:scim:wso2:schema": null
                                                                                 """)),
                         Arguments.of("Array system extension", userJson(USER_ID, """
                                                                                  , "urn:scim:wso2:schema": []
                                                                                  """)),
                         Arguments.of("Undeclared system extension", """
                                                                     {
                                                                         "schemas": ["%s"],
                                                                         "id": "%s",
                                                                         "urn:scim:wso2:schema": {
                                                                             "accountDisabled": false
                                                                         }
                                                                     }
                                                                     """.formatted(CORE_SCHEMA, USER_ID)),
                         Arguments.of("Trailing JSON object", userJson(USER_ID, "") + "{}"),
                         Arguments.of("Trailing JSON scalar", userJson(USER_ID, "") + "true"));
    }

    @Test
    void shouldReturnEmptyForValidScimNotFoundResponse() {

        var json = """
                   {
                       "schemas": ["%s"],
                       "status": "404",
                       "detail": "User not found"
                   }
                   """.formatted(ERROR_SCHEMA);

        var result = parser.parse(USER_ID, response(404, json));

        assertTrue(result.isEmpty());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidNotFoundResponses")
    void shouldRejectInvalidNotFoundResponse(String description,
                                             String json) {

        assertError(IamErrorCode.IAM_INVALID_RESPONSE, USER_ID, response(404, json));
    }

    static Stream<Arguments> invalidNotFoundResponses() {

        return Stream.of(Arguments.of("HTML proxy response", "<html>Not Found</html>"),
                         Arguments.of("Generic JSON response", """
                                                               {"status": "404"}
                                                               """),
                         Arguments.of("Incorrect error schema", """
                                                                {
                                                                    "schemas": ["%s"],
                                                                    "status": "404"
                                                                }
                                                                """.formatted(CORE_SCHEMA)),
                         Arguments.of("Incorrect embedded status", """
                                                                   {
                                                                       "schemas": ["%s"],
                                                                       "status": "403"
                                                                   }
                                                                   """.formatted(ERROR_SCHEMA)),
                         Arguments.of("Numeric embedded status", """
                                                                 {
                                                                     "schemas": ["%s"],
                                                                     "status": 404
                                                                 }
                                                                 """.formatted(ERROR_SCHEMA)),
                         Arguments.of("Missing embedded status", """
                                                                 {"schemas": ["%s"]}
                                                                 """.formatted(ERROR_SCHEMA)),
                         Arguments.of("Unexpected identity in error response", """
                                                                               {
                                                                                   "schemas": ["%s"],
                                                                                   "status": "404",
                                                                                   "id": "%s"
                                                                               }
                                                                               """.formatted(ERROR_SCHEMA, USER_ID)),
                         Arguments.of("Mixed error and User schemas", """
                                                                      {
                                                                          "schemas": ["%s", "%s"],
                                                                          "status": "404"
                                                                      }
                                                                      """.formatted(ERROR_SCHEMA, CORE_SCHEMA)));
    }

    @Test
    void shouldRejectNullResponse() {

        assertError(IamErrorCode.IAM_INVALID_RESPONSE, USER_ID, null);
    }

    @Test
    void shouldRejectNullResponseBody() {

        assertError(IamErrorCode.IAM_INVALID_RESPONSE,
                    USER_ID,
                    new Wso2ScimHttpClient.ScimResponse(200,
                                                        null));
    }

    @Test
    void shouldRejectEmptyResponseBody() {

        assertError(IamErrorCode.IAM_INVALID_RESPONSE,
                    USER_ID,
                    new Wso2ScimHttpClient.ScimResponse(200,
                                                        new byte[0]));
    }

    @Test
    void shouldRejectOversizedResponseBody() {

        byte[] oversizedBody = new byte[(64 * 1024) + 1];

        assertError(IamErrorCode.IAM_INVALID_RESPONSE,
                    USER_ID,
                    new Wso2ScimHttpClient.ScimResponse(200,
                                                        oversizedBody));
    }

    @ParameterizedTest
    @ValueSource(ints = {201, 204, 301, 400, 401, 403, 429, 500, 502, 503})
    void shouldRejectUnexpectedHttpStatus(int httpStatus) {

        assertError(IamErrorCode.IAM_INVALID_RESPONSE, USER_ID, response(httpStatus, userJson(USER_ID, "")));
    }

    @Test
    void shouldNotExposeSensitiveResponseContent() {

        String sensitiveValue = "synthetic-sensitive-value";

        var json = """
                   {
                       "id": "%s",
                       "unexpected":
                   """.formatted(sensitiveValue);

        var exception = assertThrows(IamException.class, () -> parser.parse(USER_ID, response(200, json)));

        assertAll(() -> assertEquals(IamErrorCode.IAM_INVALID_RESPONSE, exception.getCode()),
                  () -> assertFalse(exception.getMessage()
                          .contains(sensitiveValue)),
                  () -> assertNull(exception.getCause()));
    }

    private IamUser parseUser(String json) {

        return parser.parse(USER_ID, response(200, json))
                .orElseThrow();
    }

    private void assertError(IamErrorCode expectedCode,
                             String requestedUserId,
                             Wso2ScimHttpClient.ScimResponse response) {

        var exception = assertThrows(IamException.class, () -> parser.parse(requestedUserId, response));

        assertAll(() -> assertEquals(expectedCode, exception.getCode()), () -> assertNull(exception.getCause()));
    }

    private static Wso2ScimHttpClient.ScimResponse response(int httpStatus,
                                                            String json) {

        return new Wso2ScimHttpClient.ScimResponse(httpStatus,
                                                   json.getBytes(StandardCharsets.UTF_8));
    }

    private static String userJson(String userId,
                                   String additionalAttributes) {

        return """
               {
                   "schemas": ["%s", "%s"],
                   "id": "%s"
                   %s
               }
               """.formatted(CORE_SCHEMA, SYSTEM_SCHEMA, userId, additionalAttributes);
    }

    private static String systemAttributes(String attributes) {

        return """
               ,
               "%s": {
                   %s
               }
               """.formatted(SYSTEM_SCHEMA, attributes);
    }
}
