package com.company.assurance.dbops.project.repository;

import java.time.Clock;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import com.company.assurance.dbops.project.authorization.ProjectRole;
import com.company.assurance.dbops.project.entity.ProjectMember;
import com.company.assurance.dbops.project.exception.ProjectMemberAlreadyExistsException;
import com.company.assurance.dbops.project.exception.ProjectNotFoundException;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class ProjectMemberRepositoryTests {

    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    @Autowired
    private ProjectMemberRepository repository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private Clock clock;

    private String projectId;
    private String otherProjectId;

    @BeforeEach
    void setUp() {

        projectId = createPersistedProject();
        otherProjectId = createPersistedProject();
    }

    @Test
    void insertsAndRetrievesMembership() {

        ProjectMember member = member(projectId, "developer-01", ProjectRole.PROJECT_ADMIN, true);

        repository.insert(member);

        ProjectMember actual = repository.findByProjectIdAndUserId(projectId, member.userId())
                .orElseThrow();

        assertEquals(member, actual);
    }

    @Test
    void returnsEmptyForUnknownUser() {

        assertTrue(repository.findByProjectIdAndUserId(projectId, "unknown-user")
                .isEmpty());
    }

    @Test
    void doesNotReturnMembershipFromAnotherProject() {

        ProjectMember member = member(otherProjectId, "developer-01", ProjectRole.PROJECT_ADMIN, true);

        repository.insert(member);

        assertTrue(repository.findByProjectIdAndUserId(projectId, member.userId())
                .isEmpty());
    }

    @Test
    void findsMembershipByProjectAndMemberId() {

        ProjectMember member = member(projectId, "developer-01", ProjectRole.VIEWER, true);

        repository.insert(member);

        assertEquals(member,
                     repository.findByProjectIdAndMemberId(projectId, member.id())
                             .orElseThrow());
    }

    @Test
    void rejectsCrossProjectMemberLookup() {

        ProjectMember member = member(otherProjectId, "developer-01", ProjectRole.VIEWER, true);

        repository.insert(member);

        assertTrue(repository.findByProjectIdAndMemberId(projectId, member.id())
                .isEmpty());
    }

    @Test
    void listsOnlyMembersOfRequestedProject() {

        ProjectMember first = member(projectId, "developer-01", ProjectRole.DBA, true);

        ProjectMember second = member(projectId, "developer-02", ProjectRole.VIEWER, false);

        ProjectMember unrelated = member(otherProjectId, "developer-03", ProjectRole.PROJECT_ADMIN, true);

        repository.insert(first);
        repository.insert(second);
        repository.insert(unrelated);

        assertEquals(java.util.List.of(first, second), repository.findByProjectId(projectId));
    }

    @Test
    void allowsDifferentRolesInDifferentProjects() {

        ProjectMember first = member(projectId, "developer-01", ProjectRole.PROJECT_ADMIN, true);

        ProjectMember second = member(otherProjectId, "developer-01", ProjectRole.VIEWER, true);

        repository.insert(first);
        repository.insert(second);

        assertEquals(ProjectRole.PROJECT_ADMIN,
                     repository.findByProjectIdAndUserId(projectId, first.userId())
                             .orElseThrow()
                             .role());

        assertEquals(ProjectRole.VIEWER,
                     repository.findByProjectIdAndUserId(otherProjectId, second.userId())
                             .orElseThrow()
                             .role());
    }

    @Test
    void rejectsDuplicateMembership() {

        repository.insert(member(projectId, "developer-01", ProjectRole.VIEWER, true));

        ProjectMember duplicate = member(projectId, "developer-01", ProjectRole.DBA, true);

        assertThrows(ProjectMemberAlreadyExistsException.class, () -> repository.insert(duplicate));
    }

    @Test
    void updatesMembershipRole() {

        ProjectMember member = member(projectId, "developer-01", ProjectRole.VIEWER, true);

        repository.insert(member);

        assertTrue(repository.updateRole(projectId, member.id(), ProjectRole.DBA));

        assertEquals(ProjectRole.DBA,
                     repository.findByProjectIdAndMemberId(projectId, member.id())
                             .orElseThrow()
                             .role());
    }

    @Test
    void preventsCrossProjectRoleUpdate() {

        ProjectMember member = member(otherProjectId, "developer-01", ProjectRole.VIEWER, true);

        repository.insert(member);

        assertFalse(repository.updateRole(projectId, member.id(), ProjectRole.PROJECT_ADMIN));

        assertEquals(member,
                     repository.findByProjectIdAndMemberId(otherProjectId, member.id())
                             .orElseThrow());
    }

    @Test
    void disablesMembershipWithoutDeletingIt() {

        ProjectMember member = member(projectId, "developer-01", ProjectRole.DBA, true);

        repository.insert(member);

        assertTrue(repository.updateEnabled(projectId, member.id(), false));

        ProjectMember actual = repository.findByProjectIdAndMemberId(projectId, member.id())
                .orElseThrow();

        assertFalse(actual.enabled());
        assertEquals(member.role(), actual.role());
        assertEquals(member.createdAt(), actual.createdAt());
        assertEquals(member.createdBy(), actual.createdBy());
    }

    @Test
    void reEnablesExistingMembership() {

        ProjectMember member = member(projectId, "developer-01", ProjectRole.VIEWER, false);

        repository.insert(member);

        assertTrue(repository.updateEnabled(projectId, member.id(), true));

        assertTrue(repository.findByProjectIdAndMemberId(projectId, member.id())
                .orElseThrow()
                .enabled());
    }

    @Test
    void preventsCrossProjectMembershipDisable() {

        ProjectMember member = member(otherProjectId, "developer-01", ProjectRole.DBA, true);

        repository.insert(member);

        assertFalse(repository.updateEnabled(projectId, member.id(), false));

        assertTrue(repository.findByProjectIdAndMemberId(otherProjectId, member.id())
                .orElseThrow()
                .enabled());
    }

    @Test
    void countsOnlyActiveAdministratorsInRequestedProject() {

        repository.insert(member(projectId, "admin-01", ProjectRole.PROJECT_ADMIN, true));

        repository.insert(member(projectId, "admin-02", ProjectRole.PROJECT_ADMIN, false));

        repository.insert(member(projectId, "developer-01", ProjectRole.DBA, true));

        repository.insert(member(otherProjectId, "admin-03", ProjectRole.PROJECT_ADMIN, true));

        assertEquals(1L, repository.countActiveAdministrators(projectId));
    }

    @Test
    void returnsZeroWhenNoActiveAdministratorsExist() {

        assertEquals(0L, repository.countActiveAdministrators(projectId));
    }

    @Test
    void treatsSqlInjectionPayloadAsLiteralValue() {

        repository.insert(member(projectId, "developer-01", ProjectRole.PROJECT_ADMIN, true));

        assertTrue(repository.findByProjectIdAndUserId(projectId, "' OR '1'='1' --")
                .isEmpty());
    }

    @Test
    void preservesCaseSensitiveUserIdentity() {

        repository.insert(member(projectId, "Developer-01", ProjectRole.VIEWER, true));

        assertTrue(repository.findByProjectIdAndUserId(projectId, "Developer-01")
                .isPresent());

        assertTrue(repository.findByProjectIdAndUserId(projectId, "developer-01")
                .isEmpty());
    }

    @Test
    void locksExistingProject() {
        // Use an actual project ID inserted by your existing test fixture.
        String projectId = createPersistedProject();
        assertDoesNotThrow(() -> repository.lockProject(projectId));
    }

    @Test
    void throwsExceptionWhenProjectDoesNotExist() {
        String projectId = UUID.randomUUID()
                .toString();

        assertThrows(ProjectNotFoundException.class, () -> repository.lockProject(projectId));
    }

    private String createPersistedProject() {
        String projectId = UUID.randomUUID()
                .toString();
        String projectCode = "TEST_" + UUID.randomUUID()
                .toString()
                .replace("-", "")
                .substring(0, 12)
                .toUpperCase(Locale.ROOT);

        jdbcTemplate.update("""
                            INSERT INTO db_project (
                                id,
                                project_code,
                                project_name,
                                owner_name,
                                status,
                                promotion_mode,
                                created_by,
                                created_at,
                                updated_at
                            )
                            VALUES (?, ?, ?, ?, ?, ?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                            """, projectId, projectCode, "Repository Lock Test", "Test Team", "ACTIVE", "SEQUENTIAL", "test-user");

        return projectId;
    }

    private static ProjectMember member(String projectId,
                                        String userId,
                                        ProjectRole role,
                                        boolean enabled) {

        return new ProjectMember(UUID.randomUUID()
                .toString(),
                                 projectId,
                                 userId,
                                 role,
                                 enabled,
                                 "test-admin",
                                 NOW);
    }
}
