package com.company.assurance.dbops.datasource.validation;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import com.company.assurance.dbops.common.exception.BadRequestException;
import com.company.assurance.dbops.datasource.engine.DatabaseEngine;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DataSourceJdbcUrlValidatorTests {

    private final DataSourceJdbcUrlValidator validator = new DataSourceJdbcUrlValidator();

    @ParameterizedTest
    @ValueSource(strings = {"jdbc:oracle:thin:@//127.0.0.1:1523/FREEPDB1", "jdbc:oracle:thin:@localhost:1521:ORCL", "jdbc:oracle:thin:@(DESCRIPTION=(ADDRESS=(PROTOCOL=TCP)(HOST=localhost)(PORT=1521))(CONNECT_DATA=(SERVICE_NAME=FREEPDB1)))"})
    void acceptsCompatibleOracleJdbcUrl(String jdbcUrl) {

        assertDoesNotThrow(() -> validator.validate(DatabaseEngine.ORACLE, jdbcUrl));
    }

    @ParameterizedTest
    @ValueSource(strings = {"jdbc:postgresql://127.0.0.1:5433/core", "jdbc:postgresql://localhost:5432/dbops", "jdbc:postgresql://localhost:5432/dbops?sslmode=require"})
    void acceptsCompatiblePostgreSqlJdbcUrl(String jdbcUrl) {

        assertDoesNotThrow(() -> validator.validate(DatabaseEngine.POSTGRESQL, jdbcUrl));
    }

    @Test
    void rejectsMissingDatabaseEngine() {

        assertThrows(BadRequestException.class, () -> validator.validate(null, "jdbc:postgresql://localhost:5432/dbops"));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "   ", "\t", "\n"})
    void rejectsMissingOrBlankJdbcUrl(String jdbcUrl) {

        assertThrows(BadRequestException.class, () -> validator.validate(DatabaseEngine.POSTGRESQL, jdbcUrl));
    }

    @ParameterizedTest
    @ValueSource(strings = {"jdbc:postgresql://localhost:5432/dbops", "jdbc:mysql://localhost:3306/dbops", "jdbc:sqlserver://localhost:1433", "jdbc:h2:mem:test", "jdbc:oracle:oci:@ORCL", "https://localhost:1521", "oracle:thin:@localhost:1521:ORCL"})
    void rejectsIncompatibleOracleJdbcUrl(String jdbcUrl) {

        assertThrows(BadRequestException.class, () -> validator.validate(DatabaseEngine.ORACLE, jdbcUrl));
    }

    @ParameterizedTest
    @ValueSource(strings = {"jdbc:oracle:thin:@//localhost:1521/ORCL", "jdbc:mysql://localhost:3306/dbops", "jdbc:sqlserver://localhost:1433", "jdbc:h2:mem:test", "jdbc:postgresql:dbops", "https://localhost:5432/dbops", "postgresql://localhost:5432/dbops"})
    void rejectsIncompatiblePostgreSqlJdbcUrl(String jdbcUrl) {

        assertThrows(BadRequestException.class, () -> validator.validate(DatabaseEngine.POSTGRESQL, jdbcUrl));
    }

    @ParameterizedTest
    @ValueSource(strings = {" jdbc:postgresql://localhost:5432/dbops", "\tjdbc:postgresql://localhost:5432/dbops", "JDBC:POSTGRESQL://localhost:5432/dbops"})
    void rejectsNonCanonicalPostgreSqlJdbcPrefix(String jdbcUrl) {

        assertThrows(BadRequestException.class, () -> validator.validate(DatabaseEngine.POSTGRESQL, jdbcUrl));
    }
}
