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
import com.company.assurance.dbops.datasource.config.OperationalDataSourcePolicyProperties;
import com.company.assurance.dbops.datasource.config.OperationalDataSourcePolicyProperties.AllowedOperationalDataSource;
import com.company.assurance.dbops.datasource.config.PoolProperties;
import com.company.assurance.dbops.datasource.engine.DatabaseEngine;
import com.company.assurance.dbops.environment.Environment;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

public class OperationalDataSourcePolicyValidatorTests {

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

            assertRejected(OperationalDataSourcePolicyRejectionReason.TARGET_NOT_REGISTERED,
                           () -> validator(List.of(registration(APPROVED_URL, true)), List.of()));
        }

        @Test
        void rejectsDifferentUrl() {

            assertRejected(OperationalDataSourcePolicyRejectionReason.JDBC_URL_MISMATCH,
                           () -> validator(List.of(registration(UNAPPROVED_URL, true)), List.of(approval(Environment.UAT, true))));
        }

        @Test
        void rejectsApprovalForDifferentEnvironment() {

            assertRejected(OperationalDataSourcePolicyRejectionReason.TARGET_NOT_REGISTERED,
                           () -> validator(List.of(registration(APPROVED_URL, true)), List.of(approval(Environment.STAGE, true))));
        }

        @Test
        void rejectsIncorrectEngineAtStartup() {

            var oracleApproval = new AllowedOperationalDataSource(PROJECT_CODE,
                                                                  Environment.UAT,
                                                                  DATA_SOURCE_CODE,
                                                                  DatabaseEngine.ORACLE,
                                                                  APPROVED_ORACLE_URL,
                                                                  true);

            assertRejected(OperationalDataSourcePolicyRejectionReason.ENGINE_MISMATCH,
                           () -> validator(List.of(registration(APPROVED_URL, true)), List.of(oracleApproval)));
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

            AllowedOperationalDataSource target = approval(Environment.UAT, true);

            var exception = assertThrows(IllegalStateException.class, () -> validator(List.of(), List.of(target, target)));

            assertEquals("Duplicate database target approval", exception.getMessage());
        }

        @Test
        void rejectsDuplicateNormalizedApprovalKeys() {

            var first = approval(Environment.UAT, true);

            var second = new AllowedOperationalDataSource("demo",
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

            var second = new AllowedOperationalDataSource(PROJECT_CODE,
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

            assertRejected(OperationalDataSourcePolicyRejectionReason.TARGET_NOT_REGISTERED,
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

            assertDoesNotThrow(() -> validator.requireAllowed(APPROVED_KEY, DatabaseEngine.POSTGRESQL, APPROVED_URL));
        }

        @Test
        void acceptsMatchingRegistration() {

            var validator = dynamicValidator();

            assertDoesNotThrow(() -> validator.requireAllowed(registration(APPROVED_URL, true)));
        }

        @Test
        void rejectsUnknownProject() {

            var key = new DataSourceKey("UNKNOWN_PROJECT",
                                        Environment.UAT,
                                        DATA_SOURCE_CODE);

            assertRejected(OperationalDataSourcePolicyRejectionReason.TARGET_NOT_REGISTERED,
                           () -> dynamicValidator().requireAllowed(key, DatabaseEngine.POSTGRESQL, APPROVED_URL));
        }

        @Test
        void rejectsUnauthorizedEnvironment() {

            var key = new DataSourceKey(PROJECT_CODE,
                                        Environment.STAGE3,
                                        DATA_SOURCE_CODE);

            assertRejected(OperationalDataSourcePolicyRejectionReason.TARGET_NOT_REGISTERED,
                           () -> dynamicValidator().requireAllowed(key, DatabaseEngine.POSTGRESQL, APPROVED_URL));
        }

        @Test
        void rejectsUnknownDataSource() {

            var key = new DataSourceKey(PROJECT_CODE,
                                        Environment.UAT,
                                        "PAYMENT_DB");

            assertRejected(OperationalDataSourcePolicyRejectionReason.TARGET_NOT_REGISTERED,
                           () -> dynamicValidator().requireAllowed(key, DatabaseEngine.POSTGRESQL, APPROVED_URL));
        }

        @Test
        void rejectsIncorrectEngine() {

            assertRejected(OperationalDataSourcePolicyRejectionReason.ENGINE_MISMATCH,
                           () -> dynamicValidator().requireAllowed(APPROVED_KEY, DatabaseEngine.ORACLE, APPROVED_URL));
        }

        @Test
        void rejectsNullEngine() {

            assertRejected(OperationalDataSourcePolicyRejectionReason.ENGINE_MISMATCH,
                           () -> dynamicValidator().requireAllowed(APPROVED_KEY, null, APPROVED_URL));
        }

        @Test
        void acceptsNormalizedTargetKey() {

            var key = new DataSourceKey(" demo ",
                                        Environment.UAT,
                                        " core_db ");

            assertDoesNotThrow(() -> dynamicValidator().requireAllowed(key, DatabaseEngine.POSTGRESQL, APPROVED_URL));
        }

        @Test
        void rejectsUnapprovedDisabledRegistrationAtRuntime() {

            var validator = validator(List.of(registration(UNAPPROVED_URL, false)), List.of());

            assertRejected(OperationalDataSourcePolicyRejectionReason.TARGET_NOT_REGISTERED,
                           () -> validator.requireAllowed(registration(UNAPPROVED_URL, false)));
        }

        @Test
        void rejectsDynamicTargetWhenPolicyIsEmpty() {

            var validator = validator(List.of(), List.of());

            assertRejected(OperationalDataSourcePolicyRejectionReason.TARGET_NOT_REGISTERED,
                           () -> validator.requireAllowed(APPROVED_KEY, DatabaseEngine.POSTGRESQL, APPROVED_URL));
        }

        @Test
        void rejectsDynamicTargetWhenPolicyListIsNull() {

            var validator = new OperationalDataSourcePolicyValidator(new OperationalDataSourcePolicyProperties(null),
                                                                     new DatabaseOperationsProperties(3,
                                                                                                      List.of()));

            assertRejected(OperationalDataSourcePolicyRejectionReason.TARGET_NOT_REGISTERED,
                           () -> validator.requireAllowed(APPROVED_KEY, DatabaseEngine.POSTGRESQL, APPROVED_URL));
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

            assertRejected(OperationalDataSourcePolicyRejectionReason.JDBC_URL_MISMATCH,
                           () -> dynamicValidator().requireAllowed(APPROVED_KEY, DatabaseEngine.POSTGRESQL, jdbcUrl));
        }

        @Test
        void rejectsRemovedApprovalAfterPolicyReinitialization() {

            var previousPolicy = dynamicValidator();

            assertDoesNotThrow(() -> previousPolicy.requireAllowed(APPROVED_KEY, DatabaseEngine.POSTGRESQL, APPROVED_URL));

            var updatedPolicy = validator(List.of(), List.of());

            assertRejected(OperationalDataSourcePolicyRejectionReason.TARGET_NOT_REGISTERED,
                           () -> updatedPolicy.requireAllowed(APPROVED_KEY, DatabaseEngine.POSTGRESQL, APPROVED_URL));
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

            assertDoesNotThrow(() -> validator.requireAllowed(APPROVED_KEY, DatabaseEngine.ORACLE, APPROVED_ORACLE_URL));
        }

        @Test
        void acceptsApprovedOracleRegistrationAtStartup() {

            var registration = registration(PROJECT_CODE, Environment.UAT, DATA_SOURCE_CODE, DatabaseEngine.ORACLE, APPROVED_ORACLE_URL, true);

            assertDoesNotThrow(() -> validator(List.of(registration), List.of(oracleApproval())));
        }

        @ParameterizedTest
        @ValueSource(strings = {"jdbc:oracle:thin:@//127.0.0.1:1521/FREEPDB1", "jdbc:oracle:thin:@//127.0.0.1:1/OTHERPDB", "jdbc:oracle:thin:@//database.invalid:1/FREEPDB1", "jdbc:oracle:thin:@127.0.0.1:1:FREE", "jdbc:oracle:thin:@//127.0.0.1:1/FREEPDB1 "})
        void rejectsModifiedOracleJdbcUrl(String jdbcUrl) {

            assertRejected(OperationalDataSourcePolicyRejectionReason.JDBC_URL_MISMATCH,
                           () -> oracleValidator().requireAllowed(APPROVED_KEY, DatabaseEngine.ORACLE, jdbcUrl));
        }

        @Test
        void rejectsPostgresqlEngineForApprovedOracleTarget() {

            assertRejected(OperationalDataSourcePolicyRejectionReason.ENGINE_MISMATCH,
                           () -> oracleValidator().requireAllowed(APPROVED_KEY, DatabaseEngine.POSTGRESQL, APPROVED_ORACLE_URL));
        }

        @Test
        void acceptsMultipleAllowedOperationalDataSources() {

            var oracleTarget = new AllowedOperationalDataSource(PROJECT_CODE,
                                                                Environment.UAT,
                                                                "ORACLE_DB",
                                                                DatabaseEngine.ORACLE,
                                                                APPROVED_ORACLE_URL,
                                                                true);

            var validator = validator(List.of(), List.of(approval(Environment.UAT, true), oracleTarget));

            assertDoesNotThrow(() -> validator.requireAllowed(APPROVED_KEY, DatabaseEngine.POSTGRESQL, APPROVED_URL));

            assertDoesNotThrow(() -> validator.requireAllowed(oracleTarget.key(), DatabaseEngine.ORACLE, APPROVED_ORACLE_URL));
        }

        @Test
        void approvalForOneProjectDoesNotAuthorizeAnotherProject() {

            var anotherProject = new DataSourceKey("ANOTHER_PROJECT",
                                                   Environment.UAT,
                                                   DATA_SOURCE_CODE);

            assertRejected(OperationalDataSourcePolicyRejectionReason.TARGET_NOT_REGISTERED,
                           () -> dynamicValidator().requireAllowed(anotherProject, DatabaseEngine.POSTGRESQL, APPROVED_URL));
        }

        @Test
        void rejectsJdbcUrlApprovedForDifferentTargetKey() {

            var anotherTarget = new AllowedOperationalDataSource(PROJECT_CODE,
                                                                 Environment.UAT,
                                                                 "PAYMENT_DB",
                                                                 DatabaseEngine.POSTGRESQL,
                                                                 UNAPPROVED_URL,
                                                                 true);

            var validator = validator(List.of(), List.of(approval(Environment.UAT, true), anotherTarget));

            assertRejected(OperationalDataSourcePolicyRejectionReason.JDBC_URL_MISMATCH,
                           () -> validator.requireAllowed(APPROVED_KEY, DatabaseEngine.POSTGRESQL, anotherTarget.jdbcUrl()));
        }
    }

    // =========================================================
    // Policy immutability
    // =========================================================

    @Nested
    class PolicyImmutability {

        @Test
        void modifyingOriginalApprovalListDoesNotChangePolicy() {

            var approvals = new ArrayList<AllowedOperationalDataSource>();

            approvals.add(approval(Environment.UAT, true));

            var validator = validator(List.of(), approvals);

            approvals.clear();

            assertDoesNotThrow(() -> validator.requireAllowed(APPROVED_KEY, DatabaseEngine.POSTGRESQL, APPROVED_URL));
        }

        @Test
        void addingApprovalToOriginalListDoesNotGrantAccess() {

            var approvals = new ArrayList<AllowedOperationalDataSource>();

            var validator = validator(List.of(), approvals);

            approvals.add(approval(Environment.UAT, true));

            assertRejected(OperationalDataSourcePolicyRejectionReason.TARGET_NOT_REGISTERED,
                           () -> validator.requireAllowed(APPROVED_KEY, DatabaseEngine.POSTGRESQL, APPROVED_URL));
        }

        @Test
        void approvalPropertiesExposeUnmodifiableList() {

            var properties = new OperationalDataSourcePolicyProperties(List.of(approval(Environment.UAT, true)));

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

            var exception = assertRejected(OperationalDataSourcePolicyRejectionReason.JDBC_URL_MISMATCH,
                                           () -> dynamicValidator().requireAllowed(APPROVED_KEY, DatabaseEngine.POSTGRESQL, requestedUrl));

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

            var exception = assertRejected(OperationalDataSourcePolicyRejectionReason.JDBC_URL_MISMATCH,
                                           () -> dynamicValidator().requireAllowed(APPROVED_KEY, DatabaseEngine.POSTGRESQL, UNAPPROVED_URL));

            assertFalse(exception.getMessage()
                    .contains(APPROVED_URL));
        }

        @Test
        void unknownTargetTakesPrecedenceOverEngineAndUrlMismatch() {

            var unknownKey = new DataSourceKey("UNKNOWN_PROJECT",
                                               Environment.UAT,
                                               DATA_SOURCE_CODE);

            assertRejected(OperationalDataSourcePolicyRejectionReason.TARGET_NOT_REGISTERED,
                           () -> dynamicValidator().requireAllowed(unknownKey, DatabaseEngine.ORACLE, UNAPPROVED_URL));
        }

        @Test
        void engineMismatchTakesPrecedenceOverUrlMismatch() {

            assertRejected(OperationalDataSourcePolicyRejectionReason.ENGINE_MISMATCH,
                           () -> dynamicValidator().requireAllowed(APPROVED_KEY, DatabaseEngine.ORACLE, UNAPPROVED_URL));
        }
    }

    // =========================================================
    // Test fixtures and assertions
    // =========================================================

    private static OperationalDataSourcePolicyValidator dynamicValidator() {

        return validator(List.of(), List.of(approval(Environment.UAT, true)));
    }

    private static OperationalDataSourcePolicyValidator oracleValidator() {

        return validator(List.of(), List.of(oracleApproval()));
    }

    private static OperationalDataSourcePolicyValidator validator(List<DataSourceRegistrationProperties> registrations,
                                                                  List<AllowedOperationalDataSource> approvals) {

        return new OperationalDataSourcePolicyValidator(new OperationalDataSourcePolicyProperties(approvals),
                                                        new DatabaseOperationsProperties(3,
                                                                                         registrations));
    }

    private static AllowedOperationalDataSource approval(Environment environment,
                                                         boolean confirmed) {

        return new AllowedOperationalDataSource(PROJECT_CODE,
                                                environment,
                                                DATA_SOURCE_CODE,
                                                DatabaseEngine.POSTGRESQL,
                                                APPROVED_URL,
                                                confirmed);
    }

    private static AllowedOperationalDataSource oracleApproval() {

        return new AllowedOperationalDataSource(PROJECT_CODE,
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

    private static OperationalDataSourceNotAllowedException assertRejected(OperationalDataSourcePolicyRejectionReason expectedReason,
                                                                           org.junit.jupiter.api.function.Executable executable) {

        var exception = assertThrows(OperationalDataSourceNotAllowedException.class, executable);

        assertEquals(expectedReason, exception.getReason());

        assertEquals(ERROR_MESSAGE, exception.getMessage());

        return exception;
    }
}
