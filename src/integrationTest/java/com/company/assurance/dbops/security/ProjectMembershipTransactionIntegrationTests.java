package com.company.assurance.dbops.security;

import java.io.Serial;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.company.assurance.dbops.fixture.ProjectMembershipFixture;
import com.company.assurance.dbops.fixture.ProjectMembershipFixtureConfiguration;
import com.company.assurance.dbops.fixture.ProjectMembershipTestFixture;
import com.company.assurance.dbops.project.authorization.ProjectRole;
import com.company.assurance.dbops.project.data.request.ProjectMemberRequest;
import com.company.assurance.dbops.project.data.request.ProjectMemberRoleRequest;
import com.company.assurance.dbops.project.data.request.ProjectMemberStatusRequest;
import com.company.assurance.dbops.project.entity.ProjectMember;
import com.company.assurance.dbops.project.repository.ProjectMemberRepository;
import com.company.assurance.dbops.project.service.ProjectMemberService;
import com.company.assurance.dbops.support.PostgreSqlIntegrationTestSupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;

@SpringBootTest
@ActiveProfiles("test")
@Import(ProjectMembershipFixtureConfiguration.class)
public class ProjectMembershipTransactionIntegrationTests extends PostgreSqlIntegrationTestSupport {

    private static final String EXPECTED_DATABASE = "dbops_concurrency_test";

    @Autowired
    private ProjectMemberService memberService;

    @MockitoSpyBean
    private ProjectMemberRepository memberRepository;

    @Autowired
    private ProjectMembershipTestFixture testFixture;

    @Autowired
    private JdbcClient jdbcClient;

    private ProjectMembershipFixture fixture;

    @BeforeEach
    void setUp() {

        assertNoActiveTransaction();

        assertThat(AopUtils.isAopProxy(memberService)).as("ProjectMemberService must be a Spring AOP proxy")
                .isTrue();

        String database = jdbcClient.sql("SELECT current_database()")
                .query(String.class)
                .single();

        assertThat(database).as("Tests must use the isolated PostgreSQL database")
                .isEqualTo(EXPECTED_DATABASE);

        fixture = testFixture.create();

        authenticate(fixture.adminA());

        assertNoActiveTransaction();
    }

    @AfterEach
    void tearDown() {

        try {
            if (fixture != null) {
                testFixture.cleanup(fixture);
            }
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    // =========================================================
    // T01: Add member transaction
    // =========================================================

    @Test
    void addMember_usesReadWriteTransaction() {

        doAnswer(invocation -> {
            assertActiveTransaction(false);

            invocation.callRealMethod();

            return null;
        }).when(memberRepository)
                .insert(argThat(member -> member != null && fixture.nonMember()
                        .equals(member.userId())));

        var response = memberService.addMember(fixture.projectAId(),
                                               new ProjectMemberRequest(fixture.nonMember(),
                                                                        ProjectRole.VIEWER));

        assertNoActiveTransaction();

        var inserted = requireMember(fixture.nonMember());

        assertThat(inserted.id()).isEqualTo(response.memberId());
        assertThat(inserted.role()).isEqualTo(ProjectRole.VIEWER);
        assertThat(inserted.enabled()).isTrue();
        assertThat(inserted.createdBy()).isEqualTo(fixture.adminA());

        verify(memberRepository).insert(argThat(member -> member != null && fixture.nonMember()
                .equals(member.userId())));
    }

    // =========================================================
    // T02: Update role transaction
    // =========================================================

    @Test
    void updateRole_usesReadWriteTransaction() {

        var target = requireMember(fixture.viewerA());

        doAnswer(invocation -> {
            assertActiveTransaction(false);

            return invocation.callRealMethod();
        }).when(memberRepository)
                .updateRole(fixture.projectAId(), target.id(), ProjectRole.OPERATOR);

        memberService.updateRole(fixture.projectAId(), target.id(), new ProjectMemberRoleRequest(ProjectRole.OPERATOR));

        assertNoActiveTransaction();

        assertThat(requireMember(fixture.viewerA()).role()).isEqualTo(ProjectRole.OPERATOR);

        verify(memberRepository).updateRole(fixture.projectAId(), target.id(), ProjectRole.OPERATOR);
    }

    // =========================================================
    // T03: Update status transaction
    // =========================================================

    @Test
    void updateStatus_usesReadWriteTransaction() {

        var target = requireMember(fixture.viewerA());

        doAnswer(invocation -> {
            assertActiveTransaction(false);

            return invocation.callRealMethod();
        }).when(memberRepository)
                .updateEnabled(fixture.projectAId(), target.id(), false);

        memberService.updateStatus(fixture.projectAId(), target.id(), new ProjectMemberStatusRequest(false));

        assertNoActiveTransaction();

        assertThat(requireMember(fixture.viewerA()).enabled()).isFalse();

        verify(memberRepository).updateEnabled(fixture.projectAId(), target.id(), false);
    }

    // =========================================================
    // T04: List members read-only transaction
    // =========================================================

    @Test
    void listMembers_usesReadOnlyTransaction() {

        var expected = snapshotMemberships(fixture.projectAId());

        clearInvocations(memberRepository);

        doAnswer(invocation -> {
            assertActiveTransaction(true);

            return invocation.callRealMethod();
        }).when(memberRepository)
                .findByProjectId(fixture.projectAId());

        var response = memberService.listMembers(fixture.projectAId());

        assertNoActiveTransaction();

        assertThat(response).hasSize(expected.size());

        assertThat(response).extracting(member -> member.memberId())
                .containsExactlyInAnyOrderElementsOf(expected.stream()
                        .map(ProjectMember::id)
                        .toList());

        verify(memberRepository).findByProjectId(fixture.projectAId());
    }

    // =========================================================
    // T05: Rollback membership insertion
    // =========================================================

    @Test
    void addMember_rollsBackOnFailure() {

        var beforeA = snapshotMemberships(fixture.projectAId());
        var beforeB = snapshotMemberships(fixture.projectBId());

        doAnswer(invocation -> {
            assertActiveTransaction(false);

            invocation.callRealMethod();

            assertThat(memberRepository.findByProjectIdAndUserId(fixture.projectAId(), fixture.nonMember())).as("Membership must exist before rollback")
                    .isPresent();

            throw new InjectedTransactionFailure();
        }).when(memberRepository)
                .insert(argThat(member -> member != null && fixture.nonMember()
                        .equals(member.userId())));

        assertThatThrownBy(() -> memberService.addMember(fixture.projectAId(),
                                                         new ProjectMemberRequest(fixture.nonMember(),
                                                                                  ProjectRole.VIEWER))).isInstanceOf(InjectedTransactionFailure.class);

        assertNoActiveTransaction();

        assertThat(memberRepository.findByProjectIdAndUserId(fixture.projectAId(), fixture.nonMember())).isEmpty();

        assertMembershipsMatch(fixture.projectAId(), beforeA);
        assertMembershipsMatch(fixture.projectBId(), beforeB);
    }

    // =========================================================
    // T06: Rollback role update
    // =========================================================

    @Test
    void updateRole_rollsBackOnFailure() {

        var target = requireMember(fixture.viewerA());

        var beforeA = snapshotMemberships(fixture.projectAId());
        var beforeB = snapshotMemberships(fixture.projectBId());

        doAnswer(invocation -> {
            assertActiveTransaction(false);

            boolean updated = (boolean) invocation.callRealMethod();

            assertThat(updated).isTrue();

            assertThat(requireMember(fixture.viewerA()).role()).as("Role must be changed before rollback")
                    .isEqualTo(ProjectRole.OPERATOR);

            throw new InjectedTransactionFailure();
        }).when(memberRepository)
                .updateRole(fixture.projectAId(), target.id(), ProjectRole.OPERATOR);

        assertThatThrownBy(() -> memberService.updateRole(fixture.projectAId(), target.id(), new ProjectMemberRoleRequest(ProjectRole.OPERATOR))).isInstanceOf(
                                                                                                                                                               InjectedTransactionFailure.class);

        assertNoActiveTransaction();

        assertThat(requireMember(fixture.viewerA())).isEqualTo(target);

        assertMembershipsMatch(fixture.projectAId(), beforeA);
        assertMembershipsMatch(fixture.projectBId(), beforeB);
    }

    // =========================================================
    // T07: Rollback status update
    // =========================================================

    @Test
    void updateStatus_rollsBackOnFailure() {

        var target = requireMember(fixture.viewerA());

        var beforeA = snapshotMemberships(fixture.projectAId());
        var beforeB = snapshotMemberships(fixture.projectBId());

        doAnswer(invocation -> {
            assertActiveTransaction(false);

            boolean updated = (boolean) invocation.callRealMethod();

            assertThat(updated).isTrue();

            assertThat(requireMember(fixture.viewerA()).enabled()).as("Membership must be disabled before rollback")
                    .isFalse();

            throw new InjectedTransactionFailure();
        }).when(memberRepository)
                .updateEnabled(fixture.projectAId(), target.id(), false);

        assertThatThrownBy(() -> memberService.updateStatus(fixture.projectAId(), target.id(), new ProjectMemberStatusRequest(false))).isInstanceOf(
                                                                                                                                                    InjectedTransactionFailure.class);

        assertNoActiveTransaction();

        assertThat(requireMember(fixture.viewerA())).isEqualTo(target);

        assertMembershipsMatch(fixture.projectAId(), beforeA);
        assertMembershipsMatch(fixture.projectBId(), beforeB);
    }

    // =========================================================
    // Transaction assertions
    // =========================================================

    private void assertActiveTransaction(boolean readOnly) {

        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).as("Service must establish an actual transaction")
                .isTrue();

        assertThat(TransactionSynchronizationManager.isSynchronizationActive()).as("Transaction synchronization must be active")
                .isTrue();

        assertThat(TransactionSynchronizationManager.isCurrentTransactionReadOnly()).as("Spring transaction read-only status")
                .isEqualTo(readOnly);

        String isolation = jdbcClient.sql("SHOW transaction_isolation")
                .query(String.class)
                .single();

        assertThat(isolation).as("Effective PostgreSQL transaction isolation")
                .isEqualToIgnoringCase("read committed");
    }

    private static void assertNoActiveTransaction() {

        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).as("Test must not supply an enclosing transaction")
                .isFalse();

        assertThat(TransactionSynchronizationManager.isSynchronizationActive()).as("Transaction synchronization must be cleared")
                .isFalse();
    }

    // =========================================================
    // Database helpers
    // =========================================================

    private ProjectMember requireMember(String userId) {

        return memberRepository.findByProjectIdAndUserId(fixture.projectAId(), userId)
                .orElseThrow(() -> new AssertionError("Expected membership does not exist: " + userId));
    }

    private List<ProjectMember> snapshotMemberships(String projectId) {

        return List.copyOf(memberRepository.findByProjectId(projectId));
    }

    private void assertMembershipsMatch(String projectId,
                                        List<ProjectMember> expected) {

        assertThat(memberRepository.findByProjectId(projectId)).as("Membership integrity for project %s", projectId)
                .containsExactlyInAnyOrderElementsOf(expected);
    }

    // =========================================================
    // Authentication helper
    // =========================================================

    private static void authenticate(String userId) {

        var context = SecurityContextHolder.createEmptyContext();

        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(userId, null, List.of()));

        SecurityContextHolder.setContext(context);
    }

    // =========================================================
    // Controlled transaction failure
    // =========================================================

    private static final class InjectedTransactionFailure extends RuntimeException {

        @Serial
        private static final long serialVersionUID = 1L;

        private InjectedTransactionFailure() {
            super("Controlled failure after database mutation");
        }
    }
}
