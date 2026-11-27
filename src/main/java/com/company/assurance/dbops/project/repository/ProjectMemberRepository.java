package com.company.assurance.dbops.project.repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.company.assurance.dbops.project.authorization.ProjectRole;
import com.company.assurance.dbops.project.entity.ProjectMember;
import com.company.assurance.dbops.project.exception.ProjectMemberAlreadyExistsException;
import com.company.assurance.dbops.project.exception.ProjectNotFoundException;

@Repository
public class ProjectMemberRepository {

    private static final RowMapper<ProjectMember> ROW_MAPPER = (rs,
                                                                _) -> new ProjectMember(rs.getString("id"),
                                                                                        rs.getString("project_id"),
                                                                                        rs.getString("user_id"),
                                                                                        ProjectRole.valueOf(rs.getString("role_code")),
                                                                                        rs.getBoolean("enabled"),
                                                                                        rs.getString("created_by"),
                                                                                        rs.getTimestamp("created_at")
                                                                                                .toInstant());

    private final JdbcClient jdbcClient;

    public ProjectMemberRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public Optional<ProjectMember> findByProjectIdAndUserId(String projectId,
                                                            String userId) {

        return jdbcClient.sql("""
                              SELECT id,
                                     project_id,
                                     user_id,
                                     role_code,
                                     enabled,
                                     created_by,
                                     created_at
                              FROM db_project_member
                              WHERE project_id = :projectId
                                AND user_id = :userId
                              """)
                .param("projectId", projectId)
                .param("userId", userId)
                .query(ROW_MAPPER)
                .optional();
    }

    public Optional<ProjectMember> findById(String projectId,
                                            String memberId) {

        return jdbcClient.sql("""
                              SELECT id,
                                     project_id,
                                     user_id,
                                     role_code,
                                     enabled,
                                     created_by,
                                     created_at
                              FROM db_project_member
                              WHERE project_id = :projectId
                                AND id = :memberId
                              """)
                .param("projectId", projectId)
                .param("memberId", memberId)
                .query(ROW_MAPPER)
                .optional();
    }

    public List<ProjectMember> findByProjectId(String projectId) {

        return jdbcClient.sql("""
                              SELECT id,
                                     project_id,
                                     user_id,
                                     role_code,
                                     enabled,
                                     created_by,
                                     created_at
                              FROM db_project_member
                              WHERE project_id = :projectId
                              ORDER BY user_id, id
                              """)
                .param("projectId", projectId)
                .query(ROW_MAPPER)
                .list();
    }

    public void insert(ProjectMember member) {

        try {
            jdbcClient.sql("""
                           INSERT INTO db_project_member (
                               id,
                               project_id,
                               user_id,
                               role_code,
                               enabled,
                               created_by,
                               created_at
                           )
                           VALUES (
                               :id,
                               :projectId,
                               :userId,
                               :role,
                               :enabled,
                               :createdBy,
                               :createdAt
                           )
                           """)
                    .param("id", member.id())
                    .param("projectId", member.projectId())
                    .param("userId", member.userId())
                    .param("role",
                           member.role()
                                   .name())
                    .param("enabled", member.enabled())
                    .param("createdBy", member.createdBy())
                    .param("createdAt", Timestamp.from(member.createdAt()))
                    .update();

        } catch (DuplicateKeyException ex) {
            throw new ProjectMemberAlreadyExistsException();
        }
    }

    public boolean updateRole(String projectId,
                              String memberId,
                              ProjectRole role,
                              Instant createdAt) {

        return jdbcClient.sql("""
                              UPDATE db_project_member
                              SET role_code = :role, created_at = :createdAt
                              WHERE project_id = :projectId
                                AND id = :memberId
                              """)
                .param("role", role.name())
                .param("createdAt", createdAt)
                .param("projectId", projectId)
                .param("memberId", memberId)
                .update() == 1;
    }

    public boolean updateEnabled(String projectId,
                                 String memberId,
                                 boolean enabled) {

        return jdbcClient.sql("""
                              UPDATE db_project_member
                              SET enabled = :enabled
                              WHERE project_id = :projectId
                                AND id = :memberId
                              """)
                .param("enabled", enabled)
                .param("projectId", projectId)
                .param("memberId", memberId)
                .update() == 1;
    }

    public long countActiveAdministrators(String projectId) {

        return jdbcClient.sql("""
                              SELECT COUNT(*)
                              FROM db_project_member
                              WHERE project_id = :projectId
                                AND role_code = :role
                                AND enabled = TRUE
                              """)
                .param("projectId", projectId)
                .param("role", ProjectRole.PROJECT_ADMIN.name())
                .query(Long.class)
                .single();
    }

    public void lockProject(String projectId) {
        jdbcClient.sql("""
                       SELECT id
                       FROM db_project
                       WHERE id = :projectId
                       FOR UPDATE
                       """)
                .param("projectId", projectId)
                .query(String.class)
                .optional()
                .orElseThrow(() -> new ProjectNotFoundException(projectId));
    }

    public Optional<ProjectMember> findByProjectIdAndMemberId(String projectId,
                                                              String memberId) {

        return jdbcClient.sql("""
                              SELECT id,
                                     project_id,
                                     user_id,
                                     role_code,
                                     enabled,
                                     created_by,
                                     created_at
                              FROM db_project_member
                              WHERE project_id = :projectId
                                AND id = :memberId
                              """)
                .param("projectId", projectId)
                .param("memberId", memberId)
                .query((rs,
                        ignored) -> new ProjectMember(rs.getString("id"),
                                                      rs.getString("project_id"),
                                                      rs.getString("user_id"),
                                                      ProjectRole.valueOf(rs.getString("role_code")),
                                                      rs.getBoolean("enabled"),
                                                      rs.getString("created_by"),
                                                      rs.getTimestamp("created_at")
                                                              .toInstant()))
                .optional();
    }
}
