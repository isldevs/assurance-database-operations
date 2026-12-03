package com.company.assurance.dbops.common.api;

import java.util.List;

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
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import com.company.assurance.dbops.catalog.exception.ActivityCatalogConflictException;
import com.company.assurance.dbops.catalog.exception.ActivityCatalogNotFoundException;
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
    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(DataSourceNotFoundException.class)
    ResponseEntity<ApiResponse<Void>> handleDataSourceNotFound(DataSourceNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ApiResponse.fail(ApiError.of("DATA_SOURCE_NOT_FOUND", ex.getMessage())));
    }

    @ExceptionHandler(DataSourceAlreadyExistsException.class)
    ResponseEntity<ApiResponse<Void>> handleDataSourceConflict(DataSourceAlreadyExistsException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ApiResponse.fail(ApiError.of("DATA_SOURCE_CONFLICT", ex.getMessage())));
    }

    @ExceptionHandler(ProjectNotFoundException.class)
    ResponseEntity<ApiResponse<Void>> handleNotFound(ProjectNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ApiResponse.fail(ApiError.of("PROJECT_NOT_FOUND", ex.getMessage())));
    }

    @ExceptionHandler(ProjectDataSourceNotFoundException.class)
    ResponseEntity<ApiResponse<Void>> handleProjectDataSourceNotFound(ProjectDataSourceNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ApiResponse.fail(ApiError.of("PROJECT_DATA_SOURCE_NOT_FOUND", ex.getMessage())));
    }

    @ExceptionHandler({ProjectAlreadyExistsException.class, DuplicateProjectMappingException.class})
    ResponseEntity<ApiResponse<Void>> handleConflict(RuntimeException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ApiResponse.fail(ApiError.of("PROJECT_CONFLICT", ex.getMessage())));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<ApiResponse<Void>> handleValidation(MethodArgumentNotValidException ex) {
        List<ApiErrorDetail> details = ex.getBindingResult()
                .getFieldErrors()
                .stream()
                .map(error -> new ApiErrorDetail(error.getField(),
                                                 error.getDefaultMessage()))
                .toList();
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiResponse.fail(ApiError.of("VALIDATION_FAILED", "Request validation failed", details)));
    }

    @ExceptionHandler(ConstraintViolationException.class)
    ResponseEntity<ApiResponse<Void>> handleConstraint(ConstraintViolationException ex) {
        List<ApiErrorDetail> details = ex.getConstraintViolations()
                .stream()
                .map(violation -> new ApiErrorDetail(violation.getPropertyPath()
                        .toString(),
                                                     violation.getMessage()))
                .toList();
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiResponse.fail(ApiError.of("VALIDATION_FAILED", "Request validation failed", details)));
    }

    @ExceptionHandler(VaultSecretException.class)
    ResponseEntity<ApiResponse<Void>> handleVaultSecret(VaultSecretException ex) {

        HttpStatus status = switch (ex.getCode()) {
            case "VAULT_CONNECTION_FAILED" -> HttpStatus.SERVICE_UNAVAILABLE;

            case "VAULT_SECRET_RETRIEVAL_FAILED", "VAULT_INVALID_SECRET", "VAULT_SECRET_FIELD_MISSING" -> HttpStatus.BAD_GATEWAY;

            default -> HttpStatus.INTERNAL_SERVER_ERROR;
        };

        log.error("Vault operation failed: code={}", ex.getCode());

        List<ApiErrorDetail> details = List.of(new ApiErrorDetail("vault",
                                                                  ex.getCode()));

        return ResponseEntity.status(status)
                .body(ApiResponse.fail(ApiError.of(status.name(), status.getReasonPhrase(), details)));
    }

    @ExceptionHandler(OperationalDataSourceNotAllowedException.class)
    ResponseEntity<ApiResponse<Void>> handleOperationalDataSourceNotAllowed(OperationalDataSourceNotAllowedException ex) {

        log.warn("Database target approval denied: reason={}", ex.getReason());

        ApiError error = ApiError.of(OperationalDataSourcePolicyRejectionReason.TARGET_NOT_REGISTERED.name(),
                                     "Data source target policy mismatches with this JDBC URL");

        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(ApiResponse.fail(error));
    }

    @ExceptionHandler(ProjectMemberNotFoundException.class)
    ResponseEntity<ApiResponse<Void>> handleProjectMemberNotFound() {

        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ApiResponse.fail(ApiError.of("PROJECT_MEMBER_NOT_FOUND", "Project member not found")));
    }

    @ExceptionHandler(LastProjectAdministratorException.class)
    ResponseEntity<ApiResponse<Void>> handleLastProjectAdministrator() {

        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ApiResponse.fail(ApiError.of("LAST_PROJECT_ADMINISTRATOR", "At least one enabled project administrator is required")));
    }

    @ExceptionHandler(ProjectMemberAlreadyExistsException.class)
    ResponseEntity<ApiResponse<Void>> handleProjectMemberAlreadyExists() {

        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ApiResponse.fail(ApiError.of("PROJECT_MEMBER_ALREADY_EXISTS", "Project membership already exists")));
    }

    @ExceptionHandler(ProjectAccessDeniedException.class)
    ResponseEntity<ApiResponse<Void>> handleProjectAccessDenied() {

        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(ApiResponse.fail(ApiError.of("PROJECT_ACCESS_DENIED", "You do not have permission to perform this operation")));
    }

    @ExceptionHandler(BadRequestException.class)
    ResponseEntity<ApiResponse<Void>> handleBadRequest(BadRequestException exception) {

        ApiError error = ApiError.of(exception.getCode(), exception.getMessage());

        return ResponseEntity.badRequest()
                .body(ApiResponse.fail(error));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ApiResponse<Void>> handleMessageNotReadable() {

        log.debug("Invalid request body");

        ApiError error = ApiError.of("INVALID_REQUEST_BODY", "Request body is malformed or contains invalid values.");

        return ResponseEntity.badRequest()
                .body(ApiResponse.fail(error));
    }

    @ExceptionHandler(ProjectEnvironmentNotMappedException.class)
    ResponseEntity<ApiResponse<Void>> handleProjectEnvironmentNotMapped(ProjectEnvironmentNotMappedException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ApiResponse.fail(ApiError.of("PROJECT_ENVIRONMENT_NOT_MAPPED", ex.getMessage())));
    }

    @ExceptionHandler(ProjectDataSourceDisableException.class)
    ResponseEntity<ApiResponse<Void>> handleProjectDataSourceDisable(ProjectDataSourceDisableException ex) {
        return ResponseEntity.status(HttpStatus.LOCKED)
                .body(ApiResponse.fail(ApiError.of("PROJECT_DATA_SOURCE_DISABLE", ex.getMessage())));
    }

    @ExceptionHandler(AccessDeniedException.class)
    ResponseEntity<ApiResponse<Void>> handleAccessDenied() {

        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(ApiResponse.fail(ApiError.of("ACCESS_DENIED", "You do not have permission to perform this operation")));
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<ApiResponse<Void>> invalidParameter() {
        return ResponseEntity.badRequest()
                .body(ApiResponse.fail(ApiError.of("INVALID_CATALOG_PARAMETER", "Invalid catalog request parameter")));
    }

    @ExceptionHandler(ActivityCatalogNotFoundException.class)
    ResponseEntity<ApiResponse<Void>> handleActivityCatalogNotFound(ActivityCatalogNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ApiResponse.fail(ApiError.of("ACTIVITY_CATALOG_NOT_FOUND", ex.getMessage())));
    }

    @ExceptionHandler(ActivityCatalogConflictException.class)
    ResponseEntity<ApiResponse<Void>> handleActivityCatalogConflict(ActivityCatalogConflictException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ApiResponse.fail(ApiError.of("ACTIVITY_CATALOG_CONFLICT", ex.getMessage())));
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ApiResponse<Void>> handleUnexpected(Exception ex) {

        // Exception messages and cause chains can contain SQL or credentials.
        log.error("Unexpected API failure: exceptionType={}",
                  ex.getClass()
                          .getName());

        ApiError error = ApiError.of("INTERNAL_SERVER_ERROR", "An unexpected error occurred.");

        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ApiResponse.fail(error));
    }
}
