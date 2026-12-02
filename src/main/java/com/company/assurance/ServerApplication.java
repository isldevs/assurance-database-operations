package com.company.assurance;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * Database Operations application entry point.
 *
 * <p>The primary Spring datasource provides mandatory metadata database connectivity.
 *
 * <p>Operational datasources are resolved from authorized project mappings, validated against
 * approved targets, and accessed on demand using Vault-managed credentials.
 */
@ConfigurationPropertiesScan
@SpringBootApplication
public class ServerApplication {

    public static void main(String[] args) {
        SpringApplication.run(ServerApplication.class, args);
    }
}
