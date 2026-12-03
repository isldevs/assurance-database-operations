package com.company.assurance.dbops.catalog.repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.company.assurance.dbops.catalog.entity.ActivityRiskClass;
import com.company.assurance.dbops.catalog.entity.MainActivity;
import com.company.assurance.dbops.catalog.entity.SubActivity;
import com.company.assurance.dbops.catalog.exception.ActivityCatalogConflictException;
import com.company.assurance.dbops.catalog.exception.ActivityCatalogNotFoundException;

@Repository
public class ActivityCatalogRepository {
    private final JdbcClient jdbcClient;

    public ActivityCatalogRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public List<MainActivity> listMain(boolean includeDisabled,
                                       int offset,
                                       int limit) {
        return jdbcClient.sql("""
                              SELECT id, code, name, description, risk_class, enabled, created_at, updated_at
                              FROM db_activity_type
                              WHERE (:includeDisabled = TRUE OR enabled = TRUE)
                              ORDER BY code, id
                              OFFSET :offset ROWS FETCH NEXT :limit ROWS ONLY
                              """)
                .param("includeDisabled", includeDisabled)
                .param("offset", offset)
                .param("limit", limit)
                .query((rs,
                        _) -> mapMain(rs))
                .list();
    }

    public Optional<MainActivity> findMain(String id) {
        return jdbcClient.sql("""
                              SELECT id, code, name, description, risk_class, enabled, created_at, updated_at FROM db_activity_type
                              WHERE id = :id
                              """)
                .param("id", id)
                .query((rs,
                        _) -> mapMain(rs))
                .optional();
    }

    public Optional<MainActivity> lockMain(String id) {
        return jdbcClient.sql("""
                              SELECT id, code, name, description, risk_class, enabled, created_at, updated_at FROM db_activity_type
                              WHERE id = :id FOR UPDATE
                              """)
                .param("id", id)
                .query((rs,
                        _) -> mapMain(rs))
                .optional();
    }

    public void insertMain(MainActivity value) {
        try {
            jdbcClient.sql("""
                           INSERT INTO
                               db_activity_type (id, code, name, description, risk_class, enabled, created_at, updated_at)
                           VALUES (:id, :code, :name, :description, :riskClass, :enabled, :createdAt, :updatedAt)
                           """)
                    .param("id", value.id())
                    .param("code", value.code())
                    .param("name", value.name())
                    .param("description", value.description(), Types.VARCHAR)
                    .param("riskClass",
                           value.riskClass()
                                   .name())
                    .param("enabled", value.enabled())
                    .param("createdAt", utc(value.createdAt()))
                    .param("updatedAt", utc(value.updatedAt()))
                    .update();
        } catch (DuplicateKeyException ex) {
            throw new ActivityCatalogConflictException();
        }
    }

    public void updateMain(MainActivity value) {
        int updated = jdbcClient.sql("""
                                     UPDATE db_activity_type
                                     SET name = :name,
                                         description = :description,
                                         risk_class = :riskClass,
                                         enabled = :enabled,
                                         updated_at = :updatedAt
                                     WHERE id = :id
                                     """)
                .param("id", value.id())
                .param("name", value.name())
                .param("description", value.description(), Types.VARCHAR)
                .param("riskClass",
                       value.riskClass()
                               .name())
                .param("enabled", value.enabled())
                .param("updatedAt", utc(value.updatedAt()))
                .update();
        if (updated != 1) {
            throw new ActivityCatalogNotFoundException();
        }
    }

    private static MainActivity mapMain(ResultSet rs) throws SQLException {
        return new MainActivity(rs.getString("id"),
                                rs.getString("code"),
                                rs.getString("name"),
                                rs.getString("description"),
                                ActivityRiskClass.valueOf(rs.getString("risk_class")),
                                rs.getBoolean("enabled"),
                                rs.getObject("created_at", OffsetDateTime.class)
                                        .toInstant(),
                                rs.getObject("updated_at", OffsetDateTime.class)
                                        .toInstant());
    }

    public List<SubActivity> listSub(String parentId,
                                     boolean includeDisabled,
                                     int offset,
                                     int limit) {
        return jdbcClient.sql("""
                              SELECT activity_type_id, id, code, name, description, risk_class, enabled, created_at, updated_at
                              FROM db_sub_activity_type
                              WHERE activity_type_id = :parentId AND (:includeDisabled = TRUE OR (enabled = TRUE
                                  AND EXISTS (SELECT 1 FROM db_activity_type p
                                      WHERE p.id = :parentId AND p.enabled = TRUE)))
                              ORDER BY code, id
                              OFFSET :offset ROWS FETCH NEXT :limit ROWS ONLY
                              """)
                .param("parentId", parentId)
                .param("includeDisabled", includeDisabled)
                .param("offset", offset)
                .param("limit", limit)
                .query((rs,
                        rowNum) -> mapSub(rs))
                .list();
    }

    public Optional<SubActivity> findSub(String parentId,
                                         String id) {
        return jdbcClient.sql("""
                              SELECT activity_type_id, id, code, name, description, risk_class, enabled, created_at, updated_at FROM db_sub_activity_type
                              WHERE activity_type_id = :parentId AND id = :id
                              """)
                .param("parentId", parentId)
                .param("id", id)
                .query((rs,
                        _) -> mapSub(rs))
                .optional();
    }

    public Optional<SubActivity> lockSub(String parentId,
                                         String id) {
        return jdbcClient.sql("""
                              SELECT activity_type_id, id, code, name, description, risk_class, enabled, created_at, updated_at FROM db_sub_activity_type
                              WHERE activity_type_id = :parentId AND id = :id FOR UPDATE
                              """)
                .param("parentId", parentId)
                .param("id", id)
                .query((rs,
                        _) -> mapSub(rs))
                .optional();
    }

    public void insertSub(SubActivity value) {
        try {
            jdbcClient.sql("""
                           INSERT INTO db_sub_activity_type (activity_type_id, id, code, name, description, risk_class, enabled, created_at, updated_at)
                           VALUES (:parentId, :id, :code, :name, :description, :riskClass, :enabled, :createdAt, :updatedAt)
                           """)
                    .param("parentId", value.mainActivityId())
                    .param("id", value.id())
                    .param("code", value.code())
                    .param("name", value.name())
                    .param("description", value.description(), Types.VARCHAR)
                    .param("riskClass",
                           value.riskClass()
                                   .name())
                    .param("enabled", value.enabled())
                    .param("createdAt", utc(value.createdAt()))
                    .param("updatedAt", utc(value.updatedAt()))
                    .update();
        } catch (DuplicateKeyException ex) {
            throw new ActivityCatalogConflictException();
        }
    }

    public void updateSub(SubActivity value) {
        int updated = jdbcClient.sql("""
                                     UPDATE db_sub_activity_type SET name = :name, description = :description,
                                         risk_class = :riskClass, enabled = :enabled, updated_at = :updatedAt
                                     WHERE activity_type_id = :parentId AND id = :id
                                     """)
                .param("parentId", value.mainActivityId())
                .param("id", value.id())
                .param("name", value.name())
                .param("description", value.description(), Types.VARCHAR)
                .param("riskClass",
                       value.riskClass()
                               .name())
                .param("enabled", value.enabled())
                .param("updatedAt", utc(value.updatedAt()))
                .update();
        if (updated != 1) {
            throw new ActivityCatalogNotFoundException();
        }
    }

    private static SubActivity mapSub(ResultSet rs) throws SQLException {
        return new SubActivity(rs.getString("id"),
                               rs.getString("activity_type_id"),
                               rs.getString("code"),
                               rs.getString("name"),
                               rs.getString("description"),
                               ActivityRiskClass.valueOf(rs.getString("risk_class")),
                               rs.getBoolean("enabled"),
                               rs.getObject("created_at", OffsetDateTime.class)
                                       .toInstant(),
                               rs.getObject("updated_at", OffsetDateTime.class)
                                       .toInstant());
    }

    /** Only generated identifiers and fixed event/status values enter audit details. */
    public void audit(String actor,
                      String event,
                      String correlationId,
                      String previousStatus,
                      String newStatus,
                      String entityId,
                      String previousRisk,
                      String newRisk,
                      Instant now) {
        jdbcClient.sql("""
                       INSERT INTO db_audit_event (id, event_at, actor_type, actor_id, event_type, correlation_id,
                           previous_status, new_status, details_redacted)
                       VALUES (:id, :eventAt, 'USER', :actor, :event, :correlationId, :previousStatus, :newStatus, :details)
                       """)
                .param("id",
                       UUID.randomUUID()
                               .toString())
                .param("eventAt", utc(now))
                .param("actor", actor)
                .param("event", event)
                .param("correlationId", correlationId, Types.VARCHAR)
                .param("previousStatus", previousStatus, Types.VARCHAR)
                .param("newStatus", newStatus)
                .param("details", "catalogId=" + entityId + ";previousRisk=" + previousRisk + ";newRisk=" + newRisk)
                .update();
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
