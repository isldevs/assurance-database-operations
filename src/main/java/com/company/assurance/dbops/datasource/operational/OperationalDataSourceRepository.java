package com.company.assurance.dbops.datasource.operational;

import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.company.assurance.dbops.datasource.engine.DatabaseEngine;
import com.company.assurance.dbops.environment.Environment;
import com.company.assurance.dbops.project.entity.ProjectStatus;

@Repository
public class OperationalDataSourceRepository {

    private final JdbcClient jdbcClient;

    public OperationalDataSourceRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public Optional<OperationalDataSource> findByProjectAndMapping(String projectId,
                                                                   String projectDataSourceId) {

        return jdbcClient.sql("""
                              SELECT p.id AS project_id,
                                     p.project_code,
                                     p.status AS project_status,
                                     pe.id AS project_environment_id,
                                     pe.environment_code,
                                     env.enabled AS environment_enabled,
                                     env.is_production,
                                     pe.enabled AS project_environment_enabled,
                                     ds.id AS project_datasource_id,
                                     ds.enabled AS project_datasource_enabled,
                                     src.id AS datasource_id,
                                     src.DATA_SOURCE AS datasource_code,
                                     src.enabled AS datasource_enabled,
                                     src.engine,
                                     ds.schema_name,
                                     ds.jdbc_url,
                                     ds.secret_ref
                              FROM db_project_env_datasource ds
                              INNER JOIN db_project_environment pe
                                  ON pe.id = ds.project_environment_id
                              INNER JOIN db_project p
                                  ON p.id = pe.project_id
                              INNER JOIN db_environment env
                                  ON env.code = pe.environment_code
                              INNER JOIN db_data_source src
                                  ON src.id = ds.data_source_id
                              WHERE p.id = :projectId
                                AND ds.id = :mappingId
                              """)
                .param("projectId", projectId)
                .param("mappingId", projectDataSourceId)
                .query((rs,
                        ignored) -> new OperationalDataSource(rs.getString("project_id"),
                                                              rs.getString("project_code"),
                                                              ProjectStatus.valueOf(rs.getString("project_status")),
                                                              rs.getString("project_environment_id"),
                                                              Environment.valueOf(rs.getString("environment_code")),
                                                              rs.getBoolean("environment_enabled"),
                                                              rs.getBoolean("is_production"),
                                                              rs.getBoolean("project_environment_enabled"),
                                                              rs.getString("project_datasource_id"),
                                                              rs.getBoolean("project_datasource_enabled"),
                                                              rs.getString("datasource_id"),
                                                              rs.getString("datasource_code"),
                                                              rs.getBoolean("datasource_enabled"),
                                                              DatabaseEngine.valueOf(rs.getString("engine")),
                                                              rs.getString("schema_name"),
                                                              rs.getString("jdbc_url"),
                                                              rs.getString("secret_ref")))
                .optional();
    }
}
