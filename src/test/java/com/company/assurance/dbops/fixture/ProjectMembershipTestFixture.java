package com.company.assurance.dbops.fixture;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.company.assurance.dbops.project.authorization.ProjectRole;
import com.company.assurance.dbops.project.entity.Project;
import com.company.assurance.dbops.project.entity.ProjectMember;
import com.company.assurance.dbops.project.entity.ProjectStatus;
import com.company.assurance.dbops.project.entity.PromotionMode;
import com.company.assurance.dbops.project.repository.ProjectMemberRepository;
import com.company.assurance.dbops.project.repository.ProjectRepository;

public class ProjectMembershipTestFixture {

    private final ProjectRepository projectRepository;
    private final ProjectMemberRepository memberRepository;
    private final JdbcClient jdbcClient;
    private final Clock clock;

    public ProjectMembershipTestFixture(ProjectRepository projectRepository,
                                        ProjectMemberRepository memberRepository,
                                        JdbcClient jdbcClient,
                                        Clock clock) {

        this.projectRepository = projectRepository;
        this.memberRepository = memberRepository;
        this.jdbcClient = jdbcClient;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public ProjectMembershipFixture create() {

        inspectDatabaseConstraints();

        var fixture = ProjectMembershipFixture.create();
        var now = clock.instant();

        createProject(fixture.projectAId(), fixture.projectACode(), fixture.adminA(), now);

        createProject(fixture.projectBId(), fixture.projectBCode(), fixture.adminB(), now);

        createProjectAMembers(fixture, now);
        createProjectBMembers(fixture, now);

        return fixture;
    }

    private void createProject(String projectId,
                               String projectCode,
                               String administrator,
                               Instant now) {

        var project = new Project(projectId,
                                  projectCode,
                                  "Security Test " + projectCode,
                                  "Security Test Owner",
                                  ProjectStatus.ACTIVE,
                                  PromotionMode.INDEPENDENT,
                                  administrator,
                                  now,
                                  now);

        projectRepository.insert(project);
    }

    private void createProjectAMembers(ProjectMembershipFixture fixture,
                                       Instant now) {

        createMember(fixture.projectAId(), fixture.adminA(), ProjectRole.PROJECT_ADMIN, true, fixture.adminA(), now);

        createMember(fixture.projectAId(), fixture.dbaA(), ProjectRole.DBA, true, fixture.adminA(), now);

        createMember(fixture.projectAId(), fixture.operatorA(), ProjectRole.OPERATOR, true, fixture.adminA(), now);

        createMember(fixture.projectAId(), fixture.viewerA(), ProjectRole.VIEWER, true, fixture.adminA(), now);

        createMember(fixture.projectAId(), fixture.disabledA(), ProjectRole.VIEWER, false, fixture.adminA(), now);
    }

    private void createProjectBMembers(ProjectMembershipFixture fixture,
                                       Instant now) {

        createMember(fixture.projectBId(), fixture.adminB(), ProjectRole.PROJECT_ADMIN, true, fixture.adminB(), now);

        createMember(fixture.projectBId(), fixture.dbaB(), ProjectRole.DBA, true, fixture.adminB(), now);

        createMember(fixture.projectBId(), fixture.operatorB(), ProjectRole.OPERATOR, true, fixture.adminB(), now);

        createMember(fixture.projectBId(), fixture.viewerB(), ProjectRole.VIEWER, true, fixture.adminB(), now);
    }

    private void createMember(String projectId,
                              String userId,
                              ProjectRole role,
                              boolean enabled,
                              String createdBy,
                              Instant now) {

        var member = new ProjectMember(UUID.randomUUID()
                .toString(),
                                       projectId,
                                       userId,
                                       role,
                                       enabled,
                                       createdBy,
                                       now);

        memberRepository.insert(member);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void cleanup(ProjectMembershipFixture fixture) {

        Objects.requireNonNull(fixture, "fixture must not be null");

        deleteProject(fixture.projectAId(), fixture.projectACode());
        deleteProject(fixture.projectBId(), fixture.projectBCode());
    }

    private void deleteProject(String projectId,
                               String projectCode) {

        var project = projectRepository.findById(projectId);

        if (project.isEmpty()) {
            return;
        }

        if (!project.get()
                .projectCode()
                .equals(projectCode) || !projectCode.startsWith("TEST_")) {

            throw new IllegalStateException("Refusing to delete a non-fixture project");
        }

        jdbcClient.sql("""
                       DELETE FROM db_project_member
                       WHERE project_id = :projectId
                       """)
                .param("projectId", projectId)
                .update();

        jdbcClient.sql("""
                       DELETE FROM db_project
                       WHERE id = :projectId
                         AND project_code = :projectCode
                       """)
                .param("projectId", projectId)
                .param("projectCode", projectCode)
                .update();
    }

    private void inspectDatabaseConstraints() {

        var constraints = jdbcClient.sql("""
                                         SELECT constraint_name,
                                                check_clause
                                         FROM information_schema.check_constraints
                                         WHERE LOWER(constraint_name) IN (
                                             'ck_db_project_status',
                                             'ck_db_project_promotion'
                                         )
                                         """)
                .query()
                .listOfRows();

        constraints.forEach(System.out::println);
    }
}
