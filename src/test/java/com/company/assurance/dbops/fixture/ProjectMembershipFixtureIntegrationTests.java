package com.company.assurance.dbops.fixture;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

import com.company.assurance.dbops.project.authorization.ProjectRole;
import com.company.assurance.dbops.project.entity.ProjectMember;
import com.company.assurance.dbops.project.entity.ProjectStatus;
import com.company.assurance.dbops.project.repository.ProjectMemberRepository;
import com.company.assurance.dbops.project.repository.ProjectRepository;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
@Import(ProjectMembershipFixtureConfiguration.class)
class ProjectMembershipFixtureIntegrationTests {

    private static final int PROJECT_A_MEMBER_COUNT = 5;
    private static final int PROJECT_B_MEMBER_COUNT = 4;

    @Autowired
    private ProjectMembershipTestFixture fixtureService;

    @Autowired
    private ProjectRepository projectRepository;

    @Autowired
    private ProjectMemberRepository memberRepository;

    private ProjectMembershipFixture fixture;

    @BeforeEach
    void setUp() {

        fixture = fixtureService.create();
    }

    @AfterEach
    void tearDown() {

        if (fixture != null) {
            fixtureService.cleanup(fixture);
        }
    }

    @Test
    void create_persistsBothProjects() {

        var projectA = projectRepository.findById(fixture.projectAId())
                .orElseThrow();

        var projectB = projectRepository.findById(fixture.projectBId())
                .orElseThrow();

        assertThat(projectA.projectCode()).isEqualTo(fixture.projectACode());

        assertThat(projectB.projectCode()).isEqualTo(fixture.projectBCode());

        assertThat(projectA.status()).isEqualTo(ProjectStatus.ACTIVE);

        assertThat(projectB.status()).isEqualTo(ProjectStatus.ACTIVE);

        assertThat(projectA.id()).isNotEqualTo(projectB.id());
    }

    @Test
    void create_persistsProjectAMembers() {

        var members = memberRepository.findByProjectId(fixture.projectAId());

        assertThat(members).hasSize(PROJECT_A_MEMBER_COUNT)
                .extracting(ProjectMember::userId)
                .containsExactlyInAnyOrder(fixture.adminA(), fixture.dbaA(), fixture.operatorA(), fixture.viewerA(), fixture.disabledA());
    }

    @Test
    void create_persistsProjectBMembers() {

        var members = memberRepository.findByProjectId(fixture.projectBId());

        assertThat(members).hasSize(PROJECT_B_MEMBER_COUNT)
                .extracting(ProjectMember::userId)
                .containsExactlyInAnyOrder(fixture.adminB(), fixture.dbaB(), fixture.operatorB(), fixture.viewerB());
    }

    @Test
    void create_assignsCorrectProjectARoles() {

        assertMember(fixture.projectAId(), fixture.adminA(), ProjectRole.PROJECT_ADMIN, true);

        assertMember(fixture.projectAId(), fixture.dbaA(), ProjectRole.DBA, true);

        assertMember(fixture.projectAId(), fixture.operatorA(), ProjectRole.OPERATOR, true);

        assertMember(fixture.projectAId(), fixture.viewerA(), ProjectRole.VIEWER, true);

        assertMember(fixture.projectAId(), fixture.disabledA(), ProjectRole.VIEWER, false);
    }

    @Test
    void create_assignsCorrectProjectBRoles() {

        assertMember(fixture.projectBId(), fixture.adminB(), ProjectRole.PROJECT_ADMIN, true);

        assertMember(fixture.projectBId(), fixture.dbaB(), ProjectRole.DBA, true);

        assertMember(fixture.projectBId(), fixture.operatorB(), ProjectRole.OPERATOR, true);

        assertMember(fixture.projectBId(), fixture.viewerB(), ProjectRole.VIEWER, true);
    }

    @Test
    void create_preservesProjectIsolation() {

        assertNoMembership(fixture.projectBId(), fixture.adminA(), fixture.dbaA(), fixture.operatorA(), fixture.viewerA(), fixture.disabledA());

        assertNoMembership(fixture.projectAId(), fixture.adminB(), fixture.dbaB(), fixture.operatorB(), fixture.viewerB());
    }

    @Test
    void create_doesNotPersistNonMember() {

        assertNoMembership(fixture.projectAId(), fixture.nonMember());

        assertNoMembership(fixture.projectBId(), fixture.nonMember());
    }

    @Test
    void create_preservesActiveAdministratorInvariant() {

        assertThat(memberRepository.countActiveAdministrators(fixture.projectAId())).isEqualTo(1L);

        assertThat(memberRepository.countActiveAdministrators(fixture.projectBId())).isEqualTo(1L);
    }

    @Test
    void cleanup_removesFixtureRecords() {

        fixtureService.cleanup(fixture);

        assertThat(projectRepository.findById(fixture.projectAId())).isEmpty();

        assertThat(projectRepository.findById(fixture.projectBId())).isEmpty();

        assertThat(memberRepository.findByProjectId(fixture.projectAId())).isEmpty();

        assertThat(memberRepository.findByProjectId(fixture.projectBId())).isEmpty();
    }

    @Test
    void cleanup_doesNotRemoveUnrelatedFixtures() {

        var unrelated = fixtureService.create();

        try {

            fixtureService.cleanup(fixture);

            assertThat(projectRepository.findById(unrelated.projectAId())).isPresent();

            assertThat(projectRepository.findById(unrelated.projectBId())).isPresent();

            assertThat(memberRepository.findByProjectId(unrelated.projectAId())).hasSize(PROJECT_A_MEMBER_COUNT);

            assertThat(memberRepository.findByProjectId(unrelated.projectBId())).hasSize(PROJECT_B_MEMBER_COUNT);

        } finally {
            fixtureService.cleanup(unrelated);
        }
    }

    private void assertMember(String projectId,
                              String userId,
                              ProjectRole expectedRole,
                              boolean expectedEnabled) {

        var member = memberRepository.findByProjectIdAndUserId(projectId, userId)
                .orElseThrow();

        assertThat(member.projectId()).isEqualTo(projectId);
        assertThat(member.userId()).isEqualTo(userId);
        assertThat(member.role()).isEqualTo(expectedRole);
        assertThat(member.enabled()).isEqualTo(expectedEnabled);
    }

    private void assertNoMembership(String projectId,
                                    String... userIds) {

        assertThat(userIds).allSatisfy(userId -> assertThat(memberRepository.findByProjectIdAndUserId(projectId, userId)).as(
                                                                                                                             "User %s must not belong to project %s",
                                                                                                                             userId,
                                                                                                                             projectId)
                .isEmpty());
    }
}
