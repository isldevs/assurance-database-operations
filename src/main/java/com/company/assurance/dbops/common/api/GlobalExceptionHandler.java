package com.company.assurance.dbops.common.api;

import java.util.List;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import com.company.assurance.dbops.common.exception.BadRequestException;
import com.company.assurance.dbops.datasource.api.exception.DataSourceAlreadyExistsException;
import com.company.assurance.dbops.datasource.api.exception.DataSourceNotFoundException;
import com.company.assurance.dbops.datasource.exception.VaultSecretException;
import com.company.assurance.dbops.datasource.validation.OperationalDataSourceNotAllowedException;
import com.company.assurance.dbops.datasource.validation.OperationalDataSourcePolicyRejectionReason;
import com.company.assurance.dbops.project.exception.DuplicateProjectMappingException;
import com.company.assurance.dbops.project.exception.LastProjectAdministratorException;
import com.company.assurance.dbops.project.exception.ProjectAccessDeniedException;
import com.company.assurance.dbops.project.exception.ProjectAlreadyExistsException;
import com.company.assurance.dbops.project.exception.ProjectDataSourceDisableException;
import com.company.assurance.dbops.project.exception.ProjectDataSourceNotFoundException;
import com.company.assurance.dbops.project.exception.ProjectEnvironmentNotMappedException;
import com.company.assurance.dbops.project.exception.ProjectMemberAlreadyExistsException;
import com.company.assurance.dbops.project.exception.ProjectMemberNotFoundException;
import com.company.assurance.dbops.project.exception.ProjectNotFoundException;

@RestControllerAdvice
public class GlobalExceptionHandler {
    private final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(DataSourceNotFoundException.class)
    ResponseEntity<ApiResponse<Void>> handleDataSourceNotFound(DataSourceNotFoundException ex,
                                                               HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ApiResponse.fail(ApiError.of("DATA_SOURCE_NOT_FOUND", ex.getMessage()), correlationId(request)));
    }

    @ExceptionHandler(DataSourceAlreadyExistsException.class)
    ResponseEntity<ApiResponse<Void>> handleDataSourceConflict(DataSourceAlreadyExistsException ex,
                                                               HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ApiResponse.fail(ApiError.of("DATA_SOURCE_CONFLICT", ex.getMessage()), correlationId(request)));
    }

    @ExceptionHandler(ProjectNotFoundException.class)
    ResponseEntity<ApiResponse<Void>> handleNotFound(ProjectNotFoundException ex,
                                                     HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ApiResponse.fail(ApiError.of("PROJECT_NOT_FOUND", ex.getMessage()), correlationId(request)));
    }

    @ExceptionHandler(ProjectDataSourceNotFoundException.class)
    ResponseEntity<ApiResponse<Void>> handleProjectDataSourceNotFound(ProjectDataSourceNotFoundException ex,
                                                                      HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ApiResponse.fail(ApiError.of("PROJECT_DATA_SOURCE_NOT_FOUND", ex.getMessage()), correlationId(request)));
    }

    @ExceptionHandler({ProjectAlreadyExistsException.class, DuplicateProjectMappingException.class})
    ResponseEntity<ApiResponse<Void>> handleConflict(RuntimeException ex,
                                                     HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ApiResponse.fail(ApiError.of("PROJECT_CONFLICT", ex.getMessage()), correlationId(request)));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<ApiResponse<Void>> handleValidation(MethodArgumentNotValidException ex,
                                                       HttpServletRequest request) {
        List<ApiErrorDetail> details = ex.getBindingResult()
                .getFieldErrors()
                .stream()
                .map(error -> new ApiErrorDetail(error.getField(),
                                                 error.getDefaultMessage()))
                .toList();
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiResponse.fail(ApiError.of("VALIDATION_FAILED", "Request validation failed", details), correlationId(request)));
    }

    @ExceptionHandler(ConstraintViolationException.class)
    ResponseEntity<ApiResponse<Void>> handleConstraint(ConstraintViolationException ex,
                                                       HttpServletRequest request) {
        List<ApiErrorDetail> details = ex.getConstraintViolations()
                .stream()
                .map(violation -> new ApiErrorDetail(violation.getPropertyPath()
                        .toString(),
                                                     violation.getMessage()))
                .toList();
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiResponse.fail(ApiError.of("VALIDATION_FAILED", "Request validation failed", details), correlationId(request)));
    }

    @ExceptionHandler(VaultSecretException.class)
    ResponseEntity<ApiResponse<Void>> handleVaultSecret(VaultSecretException ex,
                                                        HttpServletRequest request) {

        HttpStatus status = switch (ex.getCode()) {
            case "VAULT_CONNECTION_FAILED" -> HttpStatus.SERVICE_UNAVAILABLE;

            case "VAULT_SECRET_RETRIEVAL_FAILED", "VAULT_INVALID_SECRET", "VAULT_SECRET_FIELD_MISSING" -> HttpStatus.BAD_GATEWAY;

            default -> HttpStatus.INTERNAL_SERVER_ERROR;
        };

        log.error("Vault operation failed: code={}, correlationId={}", ex.getCode(), correlationId(request));

        List<ApiErrorDetail> details = List.of(new ApiErrorDetail("vault",
                                                                  ex.getCode()));

        return ResponseEntity.status(status)
                .body(ApiResponse.fail(ApiError.of(status.name(), status.getReasonPhrase(), details), correlationId(request)));
    }

    @ExceptionHandler(OperationalDataSourceNotAllowedException.class)
    ResponseEntity<ApiResponse<Void>> handleOperationalDataSourceNotAllowed(OperationalDataSourceNotAllowedException ex,
                                                                            HttpServletRequest request) {

        String correlationId = correlationId(request);

        log.warn("Database target approval denied: reason={}, correlationId={}", ex.getReason(), correlationId);

        ApiError error = ApiError.of(OperationalDataSourcePolicyRejectionReason.TARGET_NOT_REGISTERED.name(),
                                     "Data source target policy mismatches with this JDBC URL");

        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(ApiResponse.fail(error, correlationId));
    }

    @ExceptionHandler(ProjectMemberNotFoundException.class)
    ResponseEntity<ApiResponse<Void>> handleProjectMemberNotFound(ProjectMemberNotFoundException ex,
                                                                  HttpServletRequest request) {

        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ApiResponse.fail(ApiError.of("PROJECT_MEMBER_NOT_FOUND", "Project member not found"), correlationId(request)));
    }

    @ExceptionHandler(LastProjectAdministratorException.class)
    ResponseEntity<ApiResponse<Void>> handleLastProjectAdministrator(LastProjectAdministratorException ex,
                                                                     HttpServletRequest request) {

        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ApiResponse.fail(ApiError.of("LAST_PROJECT_ADMINISTRATOR", "At least one enabled project administrator is required"),
                                       correlationId(request)));
    }

    @ExceptionHandler(ProjectMemberAlreadyExistsException.class)
    ResponseEntity<ApiResponse<Void>> handleProjectMemberAlreadyExists(ProjectMemberAlreadyExistsException ex,
                                                                       HttpServletRequest request) {

        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ApiResponse.fail(ApiError.of("PROJECT_MEMBER_ALREADY_EXISTS", "Project membership already exists"), correlationId(request)));
    }

    @ExceptionHandler(ProjectAccessDeniedException.class)
    public ResponseEntity<ApiResponse<Void>> handleProjectAccessDenied(ProjectAccessDeniedException exception,
                                                                       HttpServletRequest request) {

        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(ApiResponse.fail(ApiError.of("PROJECT_ACCESS_DENIED", "You do not have permission to perform this operation"), correlationId(request)));
    }

    @ExceptionHandler(BadRequestException.class)
    public ResponseEntity<ApiResponse<Void>> handleBadRequest(BadRequestException exception,
                                                              HttpServletRequest request) {

        ApiError error = ApiError.of(exception.getCode(), exception.getMessage());

        return ResponseEntity.badRequest()
                .body(ApiResponse.fail(error, correlationId(request)));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiResponse<Void>> handleMessageNotReadable(HttpMessageNotReadableException ex,
                                                                      HttpServletRequest request) {

        String correlationId = correlationId(request);

        log.debug("Invalid request body: correlationId={}", correlationId);

        ApiError error = ApiError.of("INVALID_REQUEST_BODY", "Request body is malformed or contains invalid values.");

        return ResponseEntity.badRequest()
                .body(ApiResponse.fail(error, correlationId));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> handleUnexpected(Exception ex,
                                                              HttpServletRequest request) {

        String correlationId = correlationId(request);

        log.error("Unexpected API failure: correlationId={}", correlationId, ex);

        ApiError error = ApiError.of("INTERNAL_SERVER_ERROR", "An unexpected error occurred.");

        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ApiResponse.fail(error, correlationId));
    }

    @ExceptionHandler(ProjectEnvironmentNotMappedException.class)
    ResponseEntity<ApiResponse<Void>> handleProjectEnvironmentNotMapped(ProjectEnvironmentNotMappedException ex,
                                                                        HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ApiResponse.fail(ApiError.of("PROJECT_ENVIRONMENT_NOT_MAPPED", ex.getMessage()), correlationId(request)));
    }

    @ExceptionHandler(ProjectDataSourceDisableException.class)
    ResponseEntity<ApiResponse<Void>> handleProjectDataSourceDisable(ProjectDataSourceDisableException ex,
                                                                     HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.LOCKED)
                .body(ApiResponse.fail(ApiError.of("PROJECT_DATA_SOURCE_DISABLE", ex.getMessage()), correlationId(request)));
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ApiResponse<Void>> handleAccessDenied(AccessDeniedException exception,
                                                                HttpServletRequest request) {

        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(ApiResponse.fail(ApiError.of("ACCESS_DENIED", "You do not have permission to perform this operation"), correlationId(request)));
    }

    private static String correlationId(HttpServletRequest request) {
        Object value = request.getAttribute(CorrelationIdFilter.REQUEST_ATTRIBUTE);
        return value == null
                ? null
                : value.toString();
    }
}
