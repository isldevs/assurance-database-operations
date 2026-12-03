package com.company.assurance.dbops.common.api;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import com.company.assurance.dbops.catalog.exception.ActivityCatalogConflictException;
import com.company.assurance.dbops.catalog.exception.ActivityCatalogNotFoundException;
import com.company.assurance.dbops.datasource.validation.OperationalDataSourceNotAllowedException;
import com.company.assurance.dbops.datasource.validation.OperationalDataSourcePolicyRejectionReason;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

public class GlobalExceptionHandlerTests {

    private static final String CORRELATION_ID = "79c3e403-22f2-438f-a987-483108a0a721";

    private final GlobalExceptionHandler exceptionHandler = new GlobalExceptionHandler();

    private String previousCorrelationId;

    @BeforeEach
    void setUp() {
        previousCorrelationId = MDC.get(CorrelationIdFilter.MDC_KEY);
        MDC.put(CorrelationIdFilter.MDC_KEY, CORRELATION_ID);
    }

    @AfterEach
    void restoreCorrelationId() {
        if (previousCorrelationId == null) {
            MDC.remove(CorrelationIdFilter.MDC_KEY);
        } else {
            MDC.put(CorrelationIdFilter.MDC_KEY, previousCorrelationId);
        }
    }

    @Test
    void targetNotApprovedReturnsForbidden() {
        var exception = new OperationalDataSourceNotAllowedException();
        assertTargetNotApprovedResponse(exceptionHandler.handleOperationalDataSourceNotAllowed(exception));
    }

    @ParameterizedTest
    @EnumSource(OperationalDataSourcePolicyRejectionReason.class)
    void allTargetRejectionReasonsReturnSamePublicContract(OperationalDataSourcePolicyRejectionReason reason) {
        var exception = new OperationalDataSourceNotAllowedException(reason);
        assertTargetNotApprovedResponse(exceptionHandler.handleOperationalDataSourceNotAllowed(exception));
    }

    @Test
    void catalogNotFoundReturns404() {
        assertError(exceptionHandler.handleActivityCatalogNotFound(new ActivityCatalogNotFoundException()),
                    HttpStatus.NOT_FOUND,
                    "ACTIVITY_CATALOG_NOT_FOUND",
                    "Activity catalog definition not found");
    }

    @Test
    void catalogConflictReturns409() {
        assertError(exceptionHandler.handleActivityCatalogConflict(new ActivityCatalogConflictException()),
                    HttpStatus.CONFLICT,
                    "ACTIVITY_CATALOG_CONFLICT",
                    "Activity catalog code already exists or cannot be changed");
    }

    @Test
    void unexpectedExceptionDoesNotExposeInternalMessage() {
        assertError(exceptionHandler.handleUnexpected(new IllegalStateException("internal-only diagnostic")),
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "INTERNAL_SERVER_ERROR",
                    "An unexpected error occurred.");
    }

    private static void assertTargetNotApprovedResponse(ResponseEntity<ApiResponse<Void>> response) {
        assertError(response,
                    HttpStatus.FORBIDDEN,
                    OperationalDataSourcePolicyRejectionReason.TARGET_NOT_REGISTERED.name(),
                    "Data source target policy mismatches with this JDBC URL");
    }

    private static void assertError(ResponseEntity<ApiResponse<Void>> response,
                                    HttpStatus expectedStatus,
                                    String expectedCode,
                                    String expectedMessage) {
        assertEquals(expectedStatus, response.getStatusCode());
        var body = response.getBody();
        assertNotNull(body);
        assertFalse(body.success());
        assertNull(body.data());
        assertNotNull(body.error());
        assertEquals(expectedCode,
                     body.error()
                             .code());
        assertEquals(expectedMessage,
                     body.error()
                             .message());
        assertEquals(CORRELATION_ID, body.correlationId());
    }
}
