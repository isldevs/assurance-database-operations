package com.company.assurance.dbops.datasource.validation;

import org.springframework.stereotype.Component;

import com.company.assurance.dbops.common.exception.BadRequestException;
import com.company.assurance.dbops.datasource.engine.DatabaseEngine;

@Component
public class DataSourceJdbcUrlValidator {

    public void validate(DatabaseEngine engine,
                         String jdbcUrl) {

        if (engine == null || jdbcUrl == null || jdbcUrl.isBlank()) {

            throw new BadRequestException("INVALID_JDBC_URL",
                                          "Database engine and JDBC URL are required");
        }

        boolean compatible = switch (engine) {
            case ORACLE -> jdbcUrl.startsWith("jdbc:oracle:thin:@");

            case POSTGRESQL -> jdbcUrl.startsWith("jdbc:postgresql://");
        };

        if (!compatible) {

            throw new BadRequestException("INVALID_JDBC_URL",
                                          "JDBC URL is not compatible with engine");
        }
    }
}
