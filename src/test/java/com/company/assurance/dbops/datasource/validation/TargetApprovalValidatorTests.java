package com.company.assurance.dbops.datasource.validation;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import com.company.assurance.dbops.datasource.DataSourceKey;
import com.company.assurance.dbops.datasource.config.DataSourceRegistrationProperties;
import com.company.assurance.dbops.datasource.config.DatabaseOperationsProperties;
import com.company.assurance.dbops.datasource.config.PoolProperties;
import com.company.assurance.dbops.datasource.config.TargetApprovalProperties;
import com.company.assurance.dbops.datasource.config.TargetApprovalProperties.ApprovedTarget;
import com.company.assurance.dbops.datasource.engine.DatabaseEngine;
import com.company.assurance.dbops.environment.Environment;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

public class TargetApprovalValidatorTests {

    private static final String PROJECT_CODE = "DEMO";

    private static final String DATA_SOURCE_CODE = "CORE_DB";

    private static final String APPROVED_URL = "jdbc:postgresql://127.0.0.1:1/demo";

    private static final String APPROVED_ORACLE_URL = "jdbc:oracle:thin:@//127.0.0.1:1/FREEPDB1";

    private static final String UNAPPROVED_URL = "jdbc:postgresql://127.0.0.1:2/other";

    private static final String ERROR_MESSAGE = "Data source target policy mismatches with this JDBC URL";

    private static final DataSourceKey APPROVED_KEY = new DataSourceKey(PROJECT_CODE,
                                                                        Environment.UAT,
                                                                        DATA_SOURCE_CODE);

    private static final PoolProperties DEFAULT_POOL = new PoolProperties(1,
                                                                          0,
                                                                          3000,
                                                                          1000,
                                                                          60000,
                                                                          1800000,
                                                                          0);

    // =========================================================
    // Startup policy validation
    // =========================================================

    @Nested
    class StartupPolicyValidation {

        @Test
        void acceptsMatchingApproval() {

            assertDoesNotThrow(() -> validator(List.of(registration(APPROVED_URL, true)), List.of(approval(Environment.UAT, true))));
        }

        @Test
        void rejectsMissingApproval() {

            assertRejected(TargetApprovalRejectionReason.TARGET_NOT_REGISTERED, () -> validator(List.of(registration(APPROVED_URL, true)), List.of()));
        }

        @Test
        void rejectsDifferentUrl() {

            assertRejected(TargetApprovalRejectionReason.JDBC_URL_MISMATCH,
                           () -> validator(List.of(registration(UNAPPROVED_URL, true)), List.of(approval(Environment.UAT, true))));
        }

        @Test
        void rejectsApprovalForDifferentEnvironment() {

            assertRejected(TargetApprovalRejectionReason.TARGET_NOT_REGISTERED,
                           () -> validator(List.of(registration(APPROVED_URL, true)), List.of(approval(Environment.STAGE, true))));
        }

        @Test
        void rejectsIncorrectEngineAtStartup() {

            var oracleApproval = new ApprovedTarget(PROJECT_CODE,
                                                    Environment.UAT,
                                                    DATA_SOURCE_CODE,
                                                    DatabaseEngine.ORACLE,
                                                    APPROVED_ORACLE_URL,
                                                    true);

            assertRejected(TargetApprovalRejectionReason.ENGINE_MISMATCH, () -> validator(List.of(registration(APPROVED_URL, true)), List.of(oracleApproval)));
        }

        @Test
        void rejectsUnconfirmedTarget() {

            var exception = assertThrows(IllegalStateException.class,
                                         () -> validator(List.of(registration(APPROVED_URL, true)), List.of(approval(Environment.UAT, false))));

            assertEquals("Target approval requires non-production confirmation", exception.getMessage());
        }

        @Test
        void rejectsUnconfirmedTargetWithoutRegistrations() {

            assertThrows(IllegalStateException.class, () -> validator(List.of(), List.of(approval(Environment.UAT, false))));
        }

        @Test
        void rejectsDuplicateApprovals() {

            ApprovedTarget target = approval(Environment.UAT, true);

            var exception = assertThrows(IllegalStateException.class, () -> validator(List.of(), List.of(target, target)));

            assertEquals("Duplicate database target approval", exception.getMessage());
        }

        @Test
        void rejectsDuplicateNormalizedApprovalKeys() {

            var first = approval(Environment.UAT, true);

            var second = new ApprovedTarget("demo",
                                            Environment.UAT,
                                            "core_db",
                                            DatabaseEngine.POSTGRESQL,
                                            APPROVED_URL,
                                            true);

            assertThrows(IllegalStateException.class, () -> validator(List.of(), List.of(first, second)));
        }

        @Test
        void rejectsDuplicateKeysWithDifferentUrls() {

            var first = approval(Environment.UAT, true);

            var second = new ApprovedTarget(PROJECT_CODE,
                                            Environment.UAT,
                                            DATA_SOURCE_CODE,
                                            DatabaseEngine.POSTGRESQL,
                                            UNAPPROVED_URL,
                                            true);

            assertThrows(IllegalStateException.class, () -> validator(List.of(), List.of(first, second)));
        }

        @Test
        void acceptsUnapprovedDisabledRegistration() {

            assertDoesNotThrow(() -> validator(List.of(registration(UNAPPROVED_URL, false)), List.of()));
        }

        @Test
        void acceptsApprovedEnabledAndUnapprovedDisabledRegistrations() {

            var disabledRegistration = registration("OTHER_PROJECT", Environment.UAT, "OTHER_DB", DatabaseEngine.POSTGRESQL, UNAPPROVED_URL, false);

            assertDoesNotThrow(() -> validator(List.of(registration(APPROVED_URL, true), disabledRegistration), List.of(approval(Environment.UAT, true))));
        }

        @Test
        void rejectsStartupWhenAnyEnabledRegistrationIsUnapproved() {

            var unapprovedRegistration = registration("OTHER_PROJECT", Environment.UAT, "OTHER_DB", DatabaseEngine.POSTGRESQL, UNAPPROVED_URL, true);

            assertRejected(TargetApprovalRejectionReason.TARGET_NOT_REGISTERED,
                           () -> validator(List.of(registration(APPROVED_URL, true), unapprovedRegistration), List.of(approval(Environment.UAT, true))));
        }
    }

    // =========================================================
    // Runtime target validation
    // =========================================================

    @Nested
    class RuntimeTargetValidation {

        @Test
        void acceptsExactDynamicTarget() {

            var validator = dynamicValidator();

            assertDoesNotThrow(() -> validator.assertApproved(APPROVED_KEY, DatabaseEngine.POSTGRESQL, APPROVED_URL));
        }

        @Test
        void acceptsMatchingRegistration() {

            var validator = dynamicValidator();

            assertDoesNotThrow(() -> validator.assertApproved(registration(APPROVED_URL, true)));
        }

        @Test
        void rejectsUnknownProject() {

            var key = new DataSourceKey("UNKNOWN_PROJECT",
                                        Environment.UAT,
                                        DATA_SOURCE_CODE);

            assertRejected(TargetApprovalRejectionReason.TARGET_NOT_REGISTERED,
                           () -> dynamicValidator().assertApproved(key, DatabaseEngine.POSTGRESQL, APPROVED_URL));
        }

        @Test
        void rejectsUnauthorizedEnvironment() {

            var key = new DataSourceKey(PROJECT_CODE,
                                        Environment.STAGE3,
                                        DATA_SOURCE_CODE);

            assertRejected(TargetApprovalRejectionReason.TARGET_NOT_REGISTERED,
                           () -> dynamicValidator().assertApproved(key, DatabaseEngine.POSTGRESQL, APPROVED_URL));
        }

        @Test
        void rejectsUnknownDataSource() {

            var key = new DataSourceKey(PROJECT_CODE,
                                        Environment.UAT,
                                        "PAYMENT_DB");

            assertRejected(TargetApprovalRejectionReason.TARGET_NOT_REGISTERED,
                           () -> dynamicValidator().assertApproved(key, DatabaseEngine.POSTGRESQL, APPROVED_URL));
        }

        @Test
        void rejectsIncorrectEngine() {

            assertRejected(TargetApprovalRejectionReason.ENGINE_MISMATCH,
                           () -> dynamicValidator().assertApproved(APPROVED_KEY, DatabaseEngine.ORACLE, APPROVED_URL));
        }

        @Test
        void rejectsNullEngine() {

            assertRejected(TargetApprovalRejectionReason.ENGINE_MISMATCH, () -> dynamicValidator().assertApproved(APPROVED_KEY, null, APPROVED_URL));
        }

        @Test
        void acceptsNormalizedTargetKey() {

            var key = new DataSourceKey(" demo ",
                                        Environment.UAT,
                                        " core_db ");

            assertDoesNotThrow(() -> dynamicValidator().assertApproved(key, DatabaseEngine.POSTGRESQL, APPROVED_URL));
        }

        @Test
        void rejectsUnapprovedDisabledRegistrationAtRuntime() {

            var validator = validator(List.of(registration(UNAPPROVED_URL, false)), List.of());

            assertRejected(TargetApprovalRejectionReason.TARGET_NOT_REGISTERED, () -> validator.assertApproved(registration(UNAPPROVED_URL, false)));
        }

        @Test
        void rejectsDynamicTargetWhenPolicyIsEmpty() {

            var validator = validator(List.of(), List.of());

            assertRejected(TargetApprovalRejectionReason.TARGET_NOT_REGISTERED,
                           () -> validator.assertApproved(APPROVED_KEY, DatabaseEngine.POSTGRESQL, APPROVED_URL));
        }

        @Test
        void rejectsDynamicTargetWhenPolicyListIsNull() {

            var validator = new TargetApprovalValidator(new TargetApprovalProperties(null),
                                                        new DatabaseOperationsProperties(3,
                                                                                         List.of()));

            assertRejected(TargetApprovalRejectionReason.TARGET_NOT_REGISTERED,
                           () -> validator.assertApproved(APPROVED_KEY, DatabaseEngine.POSTGRESQL, APPROVED_URL));
        }
    }

    // =========================================================
    // JDBC URL integrity
    // =========================================================

    @Nested
    class JdbcUrlIntegrity {

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {" ", "jdbc:postgresql://unapproved.invalid:1/demo", "jdbc:postgresql://127.0.0.1:5432/demo", "jdbc:postgresql://127.0.0.1:1/other", "jdbc:postgresql://127.0.0.1:1/demo?sslmode=disable", "jdbc:postgresql://127.0.0.1:1/demo?sslmode=require", "jdbc:postgresql://127.0.0.1:1/demo?user=admin", "jdbc:postgresql://127.0.0.1:1/demo?password=test-secret", "jdbc:postgresql://127.0.0.1:1/demo?currentSchema=other", "jdbc:postgresql://127.0.0.1:1/demo?connectTimeout=30", "jdbc:postgresql://127.0.0.1:1,database.invalid:5432/demo", "jdbc:postgresql://localhost:1/demo", "jdbc:postgresql://127.0.0.1:1/demo ", " jdbc:postgresql://127.0.0.1:1/demo", "jdbc:postgresql://127.0.0.1:1/DEMO", "jdbc:postgresql://127.0.0.1:1/demo/", "jdbc:oracle:thin:@//127.0.0.1:1/FREEPDB1"})
        void rejectsModifiedJdbcUrl(String jdbcUrl) {

            assertRejected(TargetApprovalRejectionReason.JDBC_URL_MISMATCH,
                           () -> dynamicValidator().assertApproved(APPROVED_KEY, DatabaseEngine.POSTGRESQL, jdbcUrl));
        }

        @Test
        void rejectsRemovedApprovalAfterPolicyReinitialization() {

            var previousPolicy = dynamicValidator();

            assertDoesNotThrow(() -> previousPolicy.assertApproved(APPROVED_KEY, DatabaseEngine.POSTGRESQL, APPROVED_URL));

            var updatedPolicy = validator(List.of(), List.of());

            assertRejected(TargetApprovalRejectionReason.TARGET_NOT_REGISTERED,
                           () -> updatedPolicy.assertApproved(APPROVED_KEY, DatabaseEngine.POSTGRESQL, APPROVED_URL));
        }
    }

    // =========================================================
    // Multiple database engines
    // =========================================================

    @Nested
    class MultipleDatabaseEngines {

        @Test
        void acceptsApprovedOracleTarget() {

            var validator = oracleValidator();

            assertDoesNotThrow(() -> validator.assertApproved(APPROVED_KEY, DatabaseEngine.ORACLE, APPROVED_ORACLE_URL));
        }

        @Test
        void acceptsApprovedOracleRegistrationAtStartup() {

            var registration = registration(PROJECT_CODE, Environment.UAT, DATA_SOURCE_CODE, DatabaseEngine.ORACLE, APPROVED_ORACLE_URL, true);

            assertDoesNotThrow(() -> validator(List.of(registration), List.of(oracleApproval())));
        }

        @ParameterizedTest
        @ValueSource(strings = {"jdbc:oracle:thin:@//127.0.0.1:1521/FREEPDB1", "jdbc:oracle:thin:@//127.0.0.1:1/OTHERPDB", "jdbc:oracle:thin:@//database.invalid:1/FREEPDB1", "jdbc:oracle:thin:@127.0.0.1:1:FREE", "jdbc:oracle:thin:@//127.0.0.1:1/FREEPDB1 "})
        void rejectsModifiedOracleJdbcUrl(String jdbcUrl) {

            assertRejected(TargetApprovalRejectionReason.JDBC_URL_MISMATCH,
                           () -> oracleValidator().assertApproved(APPROVED_KEY, DatabaseEngine.ORACLE, jdbcUrl));
        }

        @Test
        void rejectsPostgresqlEngineForApprovedOracleTarget() {

            assertRejected(TargetApprovalRejectionReason.ENGINE_MISMATCH,
                           () -> oracleValidator().assertApproved(APPROVED_KEY, DatabaseEngine.POSTGRESQL, APPROVED_ORACLE_URL));
        }

        @Test
        void acceptsMultipleApprovedTargets() {

            var oracleTarget = new ApprovedTarget(PROJECT_CODE,
                                                  Environment.UAT,
                                                  "ORACLE_DB",
                                                  DatabaseEngine.ORACLE,
                                                  APPROVED_ORACLE_URL,
                                                  true);

            var validator = validator(List.of(), List.of(approval(Environment.UAT, true), oracleTarget));

            assertDoesNotThrow(() -> validator.assertApproved(APPROVED_KEY, DatabaseEngine.POSTGRESQL, APPROVED_URL));

            assertDoesNotThrow(() -> validator.assertApproved(oracleTarget.key(), DatabaseEngine.ORACLE, APPROVED_ORACLE_URL));
        }

        @Test
        void approvalForOneProjectDoesNotAuthorizeAnotherProject() {

            var anotherProject = new DataSourceKey("ANOTHER_PROJECT",
                                                   Environment.UAT,
                                                   DATA_SOURCE_CODE);

            assertRejected(TargetApprovalRejectionReason.TARGET_NOT_REGISTERED,
                           () -> dynamicValidator().assertApproved(anotherProject, DatabaseEngine.POSTGRESQL, APPROVED_URL));
        }

        @Test
        void rejectsJdbcUrlApprovedForDifferentTargetKey() {

            var anotherTarget = new ApprovedTarget(PROJECT_CODE,
                                                   Environment.UAT,
                                                   "PAYMENT_DB",
                                                   DatabaseEngine.POSTGRESQL,
                                                   UNAPPROVED_URL,
                                                   true);

            var validator = validator(List.of(), List.of(approval(Environment.UAT, true), anotherTarget));

            assertRejected(TargetApprovalRejectionReason.JDBC_URL_MISMATCH,
                           () -> validator.assertApproved(APPROVED_KEY, DatabaseEngine.POSTGRESQL, anotherTarget.jdbcUrl()));
        }
    }

    // =========================================================
    // Policy immutability
    // =========================================================

    @Nested
    class PolicyImmutability {

        @Test
        void modifyingOriginalApprovalListDoesNotChangePolicy() {

            var approvals = new ArrayList<ApprovedTarget>();

            approvals.add(approval(Environment.UAT, true));

            var validator = validator(List.of(), approvals);

            approvals.clear();

            assertDoesNotThrow(() -> validator.assertApproved(APPROVED_KEY, DatabaseEngine.POSTGRESQL, APPROVED_URL));
        }

        @Test
        void addingApprovalToOriginalListDoesNotGrantAccess() {

            var approvals = new ArrayList<ApprovedTarget>();

            var validator = validator(List.of(), approvals);

            approvals.add(approval(Environment.UAT, true));

            assertRejected(TargetApprovalRejectionReason.TARGET_NOT_REGISTERED,
                           () -> validator.assertApproved(APPROVED_KEY, DatabaseEngine.POSTGRESQL, APPROVED_URL));
        }

        @Test
        void approvalPropertiesExposeUnmodifiableList() {

            var properties = new TargetApprovalProperties(List.of(approval(Environment.UAT, true)));

            assertThrows(UnsupportedOperationException.class,
                         () -> properties.approvedTargets()
                                 .clear());
        }
    }

    // =========================================================
    // Secure rejection diagnostics
    // =========================================================

    @Nested
    class SecureRejectionDiagnostics {

        @Test
        void exceptionDoesNotExposeRequestedJdbcUrl() {

            String requestedUrl = "jdbc:postgresql://private-db.invalid:5432/payment" + "?user=admin&password=test-secret";

            var exception = assertRejected(TargetApprovalRejectionReason.JDBC_URL_MISMATCH,
                                           () -> dynamicValidator().assertApproved(APPROVED_KEY, DatabaseEngine.POSTGRESQL, requestedUrl));

            assertFalse(exception.getMessage()
                    .contains(requestedUrl));
            assertFalse(exception.getMessage()
                    .contains("private-db.invalid"));
            assertFalse(exception.getMessage()
                    .contains("test-secret"));
            assertFalse(exception.getMessage()
                    .contains("user=admin"));
        }

        @Test
        void exceptionDoesNotExposeApprovedJdbcUrl() {

            var exception = assertRejected(TargetApprovalRejectionReason.JDBC_URL_MISMATCH,
                                           () -> dynamicValidator().assertApproved(APPROVED_KEY, DatabaseEngine.POSTGRESQL, UNAPPROVED_URL));

            assertFalse(exception.getMessage()
                    .contains(APPROVED_URL));
        }

        @Test
        void unknownTargetTakesPrecedenceOverEngineAndUrlMismatch() {

            var unknownKey = new DataSourceKey("UNKNOWN_PROJECT",
                                               Environment.UAT,
                                               DATA_SOURCE_CODE);

            assertRejected(TargetApprovalRejectionReason.TARGET_NOT_REGISTERED,
                           () -> dynamicValidator().assertApproved(unknownKey, DatabaseEngine.ORACLE, UNAPPROVED_URL));
        }

        @Test
        void engineMismatchTakesPrecedenceOverUrlMismatch() {

            assertRejected(TargetApprovalRejectionReason.ENGINE_MISMATCH,
                           () -> dynamicValidator().assertApproved(APPROVED_KEY, DatabaseEngine.ORACLE, UNAPPROVED_URL));
        }
    }

    // =========================================================
    // Test fixtures and assertions
    // =========================================================

    private static TargetApprovalValidator dynamicValidator() {

        return validator(List.of(), List.of(approval(Environment.UAT, true)));
    }

    private static TargetApprovalValidator oracleValidator() {

        return validator(List.of(), List.of(oracleApproval()));
    }

    private static TargetApprovalValidator validator(List<DataSourceRegistrationProperties> registrations,
                                                     List<ApprovedTarget> approvals) {

        return new TargetApprovalValidator(new TargetApprovalProperties(approvals),
                                           new DatabaseOperationsProperties(3,
                                                                            registrations));
    }

    private static ApprovedTarget approval(Environment environment,
                                           boolean confirmed) {

        return new ApprovedTarget(PROJECT_CODE,
                                  environment,
                                  DATA_SOURCE_CODE,
                                  DatabaseEngine.POSTGRESQL,
                                  APPROVED_URL,
                                  confirmed);
    }

    private static ApprovedTarget oracleApproval() {

        return new ApprovedTarget(PROJECT_CODE,
                                  Environment.UAT,
                                  DATA_SOURCE_CODE,
                                  DatabaseEngine.ORACLE,
                                  APPROVED_ORACLE_URL,
                                  true);
    }

    private static DataSourceRegistrationProperties registration(String jdbcUrl,
                                                                 boolean enabled) {

        return registration(PROJECT_CODE, Environment.UAT, DATA_SOURCE_CODE, DatabaseEngine.POSTGRESQL, jdbcUrl, enabled);
    }

    private static DataSourceRegistrationProperties registration(String projectCode,
                                                                 Environment environment,
                                                                 String dataSourceCode,
                                                                 DatabaseEngine engine,
                                                                 String jdbcUrl,
                                                                 boolean enabled) {

        return new DataSourceRegistrationProperties(projectCode,
                                                    environment,
                                                    dataSourceCode,
                                                    engine,
                                                    jdbcUrl,
                                                    "test",
                                                    "test-fixture-not-a-real-secret",
                                                    enabled,
                                                    DEFAULT_POOL);
    }

    private static DBTargetPolicyNotApprovedException assertRejected(TargetApprovalRejectionReason expectedReason,
                                                                     org.junit.jupiter.api.function.Executable executable) {

        var exception = assertThrows(DBTargetPolicyNotApprovedException.class, executable);

        assertEquals(expectedReason, exception.getReason());

        assertEquals(ERROR_MESSAGE, exception.getMessage());

        return exception;
    }
}
