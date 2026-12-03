package com.company.assurance.dbops.datasource.operational;

import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;

import com.company.assurance.dbops.common.exception.BadRequestException;
import com.company.assurance.dbops.datasource.DataSourceKey;
import com.company.assurance.dbops.datasource.ProjectDataSourceSecretRefFactory;
import com.company.assurance.dbops.datasource.engine.DatabaseEngine;
import com.company.assurance.dbops.datasource.validation.DataSourceJdbcUrlValidator;
import com.company.assurance.dbops.datasource.validation.OperationalDataSourceNotAllowedException;
import com.company.assurance.dbops.datasource.validation.OperationalDataSourcePolicyValidator;
import com.company.assurance.dbops.environment.Environment;
import com.company.assurance.dbops.project.entity.ProjectStatus;
import com.company.assurance.dbops.project.exception.ProjectDataSourceDisableException;
import com.company.assurance.dbops.project.exception.ProjectDataSourceNotFoundException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class OperationalDataSourceResolverTests {

    private static final String PROJECT_ID = "project-1";

    private static final String PROJECT_CODE = "WING_CORE";

    private static final String ENVIRONMENT_ID = "environment-1";

    private static final String MAPPING_ID = "mapping-1";

    private static final String DATA_SOURCE_ID = "source-1";

    private static final String DATA_SOURCE_CODE = "CORE_DB";

    private static final String JDBC_URL = "jdbc:postgresql://127.0.0.1:5433/core";

    private static final String SECRET_REF = "projects/WING_CORE/environments/UAT/data-sources/CORE_DB";

    private static final DataSourceKey KEY = new DataSourceKey(PROJECT_CODE,
                                                               Environment.UAT,
                                                               DATA_SOURCE_CODE);

    private OperationalDataSourceRepository repository;

    private OperationalDataSourcePolicyValidator policyValidator;

    private DataSourceJdbcUrlValidator jdbcUrlValidator;

    private ProjectDataSourceSecretRefFactory secretRefFactory;

    private OperationalDataSourceResolver resolver;

    @BeforeEach
    void setUp() {

        repository = mock(OperationalDataSourceRepository.class);

        policyValidator = mock(OperationalDataSourcePolicyValidator.class);

        jdbcUrlValidator = spy(new DataSourceJdbcUrlValidator());

        secretRefFactory = mock(ProjectDataSourceSecretRefFactory.class);

        resolver = new OperationalDataSourceResolver(repository,
                                                     policyValidator,
                                                     jdbcUrlValidator,
                                                     secretRefFactory);
    }

    // =========================================================
    // Successful Resolution
    // =========================================================

    @Test
    void resolvesEnabledAndApprovedOperationalDataSource() {

        OperationalDataSource target = fixture().build();

        givenTarget(target);
        givenExpectedSecretReference(SECRET_REF);

        OperationalDataSource result = resolver.resolve(PROJECT_ID, MAPPING_ID);

        assertSame(target, result);

        assertEquals(KEY, result.key());

        assertEquals(DatabaseEngine.POSTGRESQL, result.engine());

        assertEquals(JDBC_URL, result.jdbcUrl());

        assertEquals(SECRET_REF, result.secretRef());
    }

    @Test
    void resolvesApprovedOracleOperationalDataSource() {

        String oracleUrl = "jdbc:oracle:thin:@//127.0.0.1:1523/FREEPDB1";

        OperationalDataSource target = fixture().engine(DatabaseEngine.ORACLE)
                .jdbcUrl(oracleUrl)
                .build();

        givenTarget(target);
        givenExpectedSecretReference(SECRET_REF);

        assertSame(target, resolver.resolve(PROJECT_ID, MAPPING_ID));

        verify(jdbcUrlValidator).validate(DatabaseEngine.ORACLE, oracleUrl);

        verify(policyValidator).requireAllowed(KEY, DatabaseEngine.ORACLE, oracleUrl);
    }

    @Test
    void performsValidationInRequiredOrder() {

        OperationalDataSource target = fixture().build();

        givenTarget(target);
        givenExpectedSecretReference(SECRET_REF);

        resolver.resolve(PROJECT_ID, MAPPING_ID);

        InOrder ordered = inOrder(repository, jdbcUrlValidator, policyValidator, secretRefFactory);

        ordered.verify(repository)
                .findByProjectAndMapping(PROJECT_ID, MAPPING_ID);

        ordered.verify(jdbcUrlValidator)
                .validate(DatabaseEngine.POSTGRESQL, JDBC_URL);

        ordered.verify(policyValidator)
                .requireAllowed(KEY, DatabaseEngine.POSTGRESQL, JDBC_URL);

        ordered.verify(secretRefFactory)
                .forMapping(PROJECT_CODE, Environment.UAT.name(), DATA_SOURCE_CODE);

        ordered.verifyNoMoreInteractions();
    }

    // =========================================================
    // Project-Scoped Metadata
    // =========================================================

    @Test
    void rejectsMissingProjectDataSourceMapping() {

        when(repository.findByProjectAndMapping(PROJECT_ID, MAPPING_ID)).thenReturn(Optional.empty());

        assertThrows(ProjectDataSourceNotFoundException.class, () -> resolver.resolve(PROJECT_ID, MAPPING_ID));

        verifyNoValidationInteractions();
    }

    @Test
    void rejectsMappingOutsideRequestedProject() {

        String unrelatedProjectId = "unrelated-project";

        when(repository.findByProjectAndMapping(unrelatedProjectId, MAPPING_ID)).thenReturn(Optional.empty());

        assertThrows(ProjectDataSourceNotFoundException.class, () -> resolver.resolve(unrelatedProjectId, MAPPING_ID));

        verify(repository).findByProjectAndMapping(unrelatedProjectId, MAPPING_ID);

        verifyNoValidationInteractions();
    }

    // =========================================================
    // Operational State Validation
    // =========================================================

    @Test
    void rejectsNonActiveProject() {

        for (ProjectStatus status : ProjectStatus.values()) {

            if (status == ProjectStatus.ACTIVE) {
                continue;
            }

            givenTarget(fixture().projectStatus(status)
                    .build());

            assertThrows(BadRequestException.class, () -> resolver.resolve(PROJECT_ID, MAPPING_ID), "Expected rejection for project status: " + status);
        }

        verifyNoValidationInteractions();
    }

    @Test
    void rejectsMissingProjectStatus() {

        givenTarget(fixture().projectStatus(null)
                .build());

        assertThrows(BadRequestException.class, () -> resolver.resolve(PROJECT_ID, MAPPING_ID));

        verifyNoValidationInteractions();
    }

    @Test
    void rejectsProductionEnvironment() {

        givenTarget(fixture().productionEnvironment(true)
                .build());

        assertThrows(BadRequestException.class, () -> resolver.resolve(PROJECT_ID, MAPPING_ID));

        verifyNoValidationInteractions();
    }

    @Test
    void rejectsDisabledEnvironment() {

        givenTarget(fixture().environmentEnabled(false)
                .build());

        assertThrows(BadRequestException.class, () -> resolver.resolve(PROJECT_ID, MAPPING_ID));

        verifyNoValidationInteractions();
    }

    @Test
    void rejectsDisabledProjectEnvironment() {

        givenTarget(fixture().projectEnvironmentEnabled(false)
                .build());

        assertThrows(BadRequestException.class, () -> resolver.resolve(PROJECT_ID, MAPPING_ID));

        verifyNoValidationInteractions();
    }

    @Test
    void rejectsDisabledDataSourceCatalogEntry() {

        givenTarget(fixture().dataSourceEnabled(false)
                .build());

        assertThrows(ProjectDataSourceDisableException.class, () -> resolver.resolve(PROJECT_ID, MAPPING_ID));

        verifyNoValidationInteractions();
    }

    @Test
    void rejectsDisabledProjectDataSourceMapping() {

        givenTarget(fixture().projectDataSourceEnabled(false)
                .build());

        assertThrows(ProjectDataSourceDisableException.class, () -> resolver.resolve(PROJECT_ID, MAPPING_ID));

        verifyNoValidationInteractions();
    }

    @Test
    void rejectsWhenBothDataSourceStatesAreDisabled() {

        givenTarget(fixture().dataSourceEnabled(false)
                .projectDataSourceEnabled(false)
                .build());

        assertThrows(ProjectDataSourceDisableException.class, () -> resolver.resolve(PROJECT_ID, MAPPING_ID));

        verifyNoValidationInteractions();
    }

    // =========================================================
    // JDBC URL Validation
    // =========================================================

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "jdbc:mysql://localhost:3306/core", "jdbc:oracle:thin:@//localhost:1521/FREEPDB1", "https://localhost:5432/core"})
    void rejectsInvalidPostgreSqlJdbcUrl(String jdbcUrl) {

        givenTarget(fixture().jdbcUrl(jdbcUrl)
                .build());

        assertThrows(BadRequestException.class, () -> resolver.resolve(PROJECT_ID, MAPPING_ID));

        verifyNoInteractions(policyValidator, secretRefFactory);
    }

    @Test
    void rejectsMissingDatabaseEngine() {

        givenTarget(fixture().engine(null)
                .build());

        assertThrows(BadRequestException.class, () -> resolver.resolve(PROJECT_ID, MAPPING_ID));

        verifyNoInteractions(policyValidator, secretRefFactory);
    }

    // =========================================================
    // Operational Datasource Policy
    // =========================================================

    @Test
    void rejectsUnapprovedOperationalDataSource() {

        givenTarget(fixture().build());

        doThrow(new OperationalDataSourceNotAllowedException()).when(policyValidator)
                .requireAllowed(KEY, DatabaseEngine.POSTGRESQL, JDBC_URL);

        assertThrows(OperationalDataSourceNotAllowedException.class, () -> resolver.resolve(PROJECT_ID, MAPPING_ID));

        verify(jdbcUrlValidator).validate(DatabaseEngine.POSTGRESQL, JDBC_URL);

        verifyNoInteractions(secretRefFactory);
    }

    // =========================================================
    // Credential Reference Validation
    // =========================================================

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "projects/OTHER_PROJECT/environments/UAT/data-sources/CORE_DB", "projects/WING_CORE/environments/STAGE/data-sources/CORE_DB", "projects/WING_CORE/environments/UAT/data-sources/OTHER_DB", "projects/WING_CORE/environments/UAT/data-sources/CORE_DB/", "projects/WING_CORE/environments/UAT/data-sources/CORE_DB/../../OTHER_DB", "PROJECTS/WING_CORE/ENVIRONMENTS/UAT/DATA-SOURCES/CORE_DB"})
    void rejectsNonCanonicalSecretReference(String secretRef) {

        givenTarget(fixture().secretRef(secretRef)
                .build());

        givenExpectedSecretReference(SECRET_REF);

        assertThrows(BadRequestException.class, () -> resolver.resolve(PROJECT_ID, MAPPING_ID));

        verify(policyValidator).requireAllowed(KEY, DatabaseEngine.POSTGRESQL, JDBC_URL);

        verify(secretRefFactory).forMapping(PROJECT_CODE, Environment.UAT.name(), DATA_SOURCE_CODE);
    }

    // =========================================================
    // Metadata Safety
    // =========================================================

    @Test
    void operationalDataSourceToStringDoesNotExposeSensitiveMetadata() {

        String description = fixture().build()
                .toString();

        assertTrue(description.contains(PROJECT_ID));

        assertTrue(description.contains(MAPPING_ID));

        assertFalse(description.contains(JDBC_URL));

        assertFalse(description.contains(SECRET_REF));
    }

    @Test
    void operationalDataSourceKeyMatchesOperationalIdentity() {

        assertEquals(KEY,
                     fixture().build()
                             .key());
    }

    // =========================================================
    // Test Helpers
    // =========================================================

    private void givenTarget(OperationalDataSource target) {

        when(repository.findByProjectAndMapping(PROJECT_ID, MAPPING_ID)).thenReturn(Optional.of(target));
    }

    private void givenExpectedSecretReference(String secretRef) {

        when(secretRefFactory.forMapping(PROJECT_CODE, Environment.UAT.name(), DATA_SOURCE_CODE)).thenReturn(secretRef);
    }

    private void verifyNoValidationInteractions() {

        verifyNoInteractions(jdbcUrlValidator, policyValidator, secretRefFactory);
    }

    private static TargetFixture fixture() {

        return new TargetFixture();
    }

    // =========================================================
    // Test-Only Fixture Builder
    // =========================================================

    private static final class TargetFixture {

        private ProjectStatus projectStatus = ProjectStatus.ACTIVE;

        private boolean environmentEnabled = true;

        private boolean productionEnvironment;

        private boolean projectEnvironmentEnabled = true;

        private boolean projectDataSourceEnabled = true;

        private boolean dataSourceEnabled = true;

        private DatabaseEngine engine = DatabaseEngine.POSTGRESQL;

        private String jdbcUrl = JDBC_URL;

        private String secretRef = SECRET_REF;

        TargetFixture projectStatus(ProjectStatus value) {

            this.projectStatus = value;

            return this;
        }

        TargetFixture environmentEnabled(boolean value) {

            this.environmentEnabled = value;

            return this;
        }

        TargetFixture productionEnvironment(boolean value) {

            this.productionEnvironment = value;

            return this;
        }

        TargetFixture projectEnvironmentEnabled(boolean value) {

            this.projectEnvironmentEnabled = value;

            return this;
        }

        TargetFixture projectDataSourceEnabled(boolean value) {

            this.projectDataSourceEnabled = value;

            return this;
        }

        TargetFixture dataSourceEnabled(boolean value) {

            this.dataSourceEnabled = value;

            return this;
        }

        TargetFixture engine(DatabaseEngine value) {

            this.engine = value;

            return this;
        }

        TargetFixture jdbcUrl(String value) {

            this.jdbcUrl = value;

            return this;
        }

        TargetFixture secretRef(String value) {

            this.secretRef = value;

            return this;
        }

        OperationalDataSource build() {

            return new OperationalDataSource(PROJECT_ID,
                                             PROJECT_CODE,
                                             projectStatus,
                                             ENVIRONMENT_ID,
                                             Environment.UAT,
                                             environmentEnabled,
                                             productionEnvironment,
                                             projectEnvironmentEnabled,
                                             MAPPING_ID,
                                             projectDataSourceEnabled,
                                             DATA_SOURCE_ID,
                                             DATA_SOURCE_CODE,
                                             dataSourceEnabled,
                                             engine,
                                             "public",
                                             jdbcUrl,
                                             secretRef);
        }
    }
}
