package com.company.assurance.dbops.common.api;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;

import com.company.assurance.dbops.datasource.validation.OperationalDataSourceNotAllowedException;
import com.company.assurance.dbops.datasource.validation.OperationalDataSourcePolicyRejectionReason;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

public class GlobalExceptionHandlerTests {

    private static final String CORRELATION_ID = "79c3e403-22f2-438f-a987-483108a0a721";

    private final GlobalExceptionHandler exceptionHandler = new GlobalExceptionHandler();

    @Test
    void targetNotApprovedReturnsForbidden() {

        MockHttpServletRequest request = createRequest();

        var exception = new OperationalDataSourceNotAllowedException();

        var response = exceptionHandler.handleOperationalDataSourceNotAllowed(exception, request);

        assertTargetNotApprovedResponse(response);
    }

    @ParameterizedTest
    @EnumSource(OperationalDataSourcePolicyRejectionReason.class)
    void allTargetRejectionReasonsReturnSamePublicContract(OperationalDataSourcePolicyRejectionReason reason) {

        MockHttpServletRequest request = createRequest();

        var exception = new OperationalDataSourceNotAllowedException(reason);

        var response = exceptionHandler.handleOperationalDataSourceNotAllowed(exception, request);

        assertTargetNotApprovedResponse(response);
    }

    private static MockHttpServletRequest createRequest() {

        MockHttpServletRequest request = new MockHttpServletRequest();

        request.setAttribute(CorrelationIdFilter.REQUEST_ATTRIBUTE, CORRELATION_ID);

        return request;
    }

    private static void assertTargetNotApprovedResponse(org.springframework.http.ResponseEntity<ApiResponse<Void>> response) {

        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());

        var body = response.getBody();

        assertNotNull(body);
        assertFalse(body.success());
        assertNull(body.data());
        assertNotNull(body.error());

        assertEquals(OperationalDataSourcePolicyRejectionReason.TARGET_NOT_REGISTERED.name(),
                     body.error()
                             .code());

        assertEquals("Data source target policy mismatches with this JDBC URL",
                     body.error()
                             .message());

        assertEquals(CORRELATION_ID, body.correlationId());
    }
}
