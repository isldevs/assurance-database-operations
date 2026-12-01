package com.company.assurance.dbops.iam.client;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import com.company.assurance.dbops.iam.exception.IamErrorCode;
import com.company.assurance.dbops.iam.exception.IamException;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

public class Wso2ScimUserDirectoryTests {

    private static final String USER_ID = "123e4567-e89b-12d3-a456-426614174000";

    private static final String DIFFERENT_USER_ID = "123e4567-e89b-12d3-a456-426614174001";

    private final Wso2ScimHttpClient httpClient = mock(Wso2ScimHttpClient.class);

    private final IamUserDirectory directory = new Wso2ScimUserDirectory(httpClient,
                                                                         new ScimUserResponseParser());

    @AfterEach
    void verifyNoUnexpectedInteractions() {

        verifyNoMoreInteractions(httpClient);
    }

    @Test
    void shouldReturnExistingUserWithExplicitAccountStatus() {

        var json = """
                   {
                       "schemas": [
                           "urn:ietf:params:scim:schemas:core:2.0:User",
                           "urn:scim:wso2:schema"
                       ],
                       "id": "%s",
                       "active": true,
                       "urn:scim:wso2:schema": {
                           "accountDisabled": false,
                           "accountLocked": false,
                           "accountState": "UNLOCKED"
                       }
                   }
                   """.formatted(USER_ID);

        when(httpClient.getUser(USER_ID)).thenReturn(response(200, json));

        var user = directory.findById(USER_ID)
                .orElseThrow();

        assertAll(() -> assertEquals(USER_ID, user.id()),
                  () -> assertEquals(Boolean.TRUE, user.active()),
                  () -> assertEquals(Boolean.FALSE, user.accountDisabled()),
                  () -> assertEquals(Boolean.FALSE, user.accountLocked()),
                  () -> assertEquals("UNLOCKED", user.accountState()));

        verify(httpClient).getUser(USER_ID);
    }

    @Test
    void shouldPreserveUnknownAccountStatus() {

        when(httpClient.getUser(USER_ID)).thenReturn(response(200, userJson(USER_ID)));

        var user = directory.findById(USER_ID)
                .orElseThrow();

        assertAll(() -> assertEquals(USER_ID, user.id()),
                  () -> assertNull(user.active()),
                  () -> assertNull(user.accountDisabled()),
                  () -> assertNull(user.accountLocked()),
                  () -> assertNull(user.accountState()));

        verify(httpClient).getUser(USER_ID);
    }

    @Test
    void shouldReturnEmptyOnlyForValidScimNotFoundResponse() {

        var json = """
                   {
                       "schemas": [
                           "urn:ietf:params:scim:api:messages:2.0:Error"
                       ],
                       "status": "404",
                       "detail": "User not found"
                   }
                   """;

        when(httpClient.getUser(USER_ID)).thenReturn(response(404, json));

        var result = directory.findById(USER_ID);

        assertTrue(result.isEmpty());

        verify(httpClient).getUser(USER_ID);
    }

    @Test
    void shouldRejectReturnedIdentityMismatch() {

        when(httpClient.getUser(USER_ID)).thenReturn(response(200, userJson(DIFFERENT_USER_ID)));

        var exception = assertThrows(IamException.class, () -> directory.findById(USER_ID));

        assertAll(() -> assertEquals(IamErrorCode.IAM_IDENTITY_MISMATCH, exception.getCode()), () -> assertNull(exception.getCause()));

        verify(httpClient).getUser(USER_ID);
    }

    @Test
    void shouldRejectMalformedScimResponse() {

        when(httpClient.getUser(USER_ID)).thenReturn(response(200, "{invalid-json"));

        var exception = assertThrows(IamException.class, () -> directory.findById(USER_ID));

        assertAll(() -> assertEquals(IamErrorCode.IAM_INVALID_RESPONSE, exception.getCode()), () -> assertNull(exception.getCause()));

        verify(httpClient).getUser(USER_ID);
    }

    @ParameterizedTest
    @EnumSource(value = IamErrorCode.class, names = {"INVALID_IAM_USER_ID", "IAM_AUTHENTICATION_FAILED", "IAM_AUTHORIZATION_FAILED", "IAM_SERVICE_UNAVAILABLE", "IAM_SERVICE_TIMEOUT", "IAM_RATE_LIMITED", "IAM_INVALID_RESPONSE"})
    void shouldPropagateControlledTransportFailure(IamErrorCode errorCode) {

        var upstreamException = new IamException(errorCode);

        when(httpClient.getUser(USER_ID)).thenThrow(upstreamException);

        var actualException = assertThrows(IamException.class, () -> directory.findById(USER_ID));

        assertAll(() -> assertSame(upstreamException, actualException),
                  () -> assertEquals(errorCode, actualException.getCode()),
                  () -> assertNull(actualException.getCause()));

        verify(httpClient).getUser(USER_ID);
    }

    private static Wso2ScimHttpClient.ScimResponse response(int statusCode,
                                                            String body) {

        return new Wso2ScimHttpClient.ScimResponse(statusCode,
                                                   body.getBytes(StandardCharsets.UTF_8));
    }

    private static String userJson(String userId) {

        return """
               {
                   "schemas": [
                       "urn:ietf:params:scim:schemas:core:2.0:User"
                   ],
                   "id": "%s"
               }
               """.formatted(userId);
    }
}
