package com.company.assurance.dbops.security;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;

import com.company.assurance.dbops.fixture.ProjectMembershipFixture;
import com.company.assurance.dbops.fixture.ProjectMembershipFixtureConfiguration;
import com.company.assurance.dbops.fixture.ProjectMembershipTestFixture;
import com.company.assurance.dbops.project.authorization.ProjectRole;
import com.company.assurance.dbops.project.data.request.ProjectMemberRequest;
import com.company.assurance.dbops.project.data.request.ProjectMemberRoleRequest;
import com.company.assurance.dbops.project.data.request.ProjectMemberStatusRequest;
import com.company.assurance.dbops.project.entity.ProjectMember;
import com.company.assurance.dbops.project.exception.LastProjectAdministratorException;
import com.company.assurance.dbops.project.exception.ProjectMemberAlreadyExistsException;
import com.company.assurance.dbops.project.repository.ProjectMemberRepository;
import com.company.assurance.dbops.project.service.ProjectMemberService;
import com.company.assurance.dbops.support.PostgreSqlIntegrationTestSupport;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
@Import(ProjectMembershipFixtureConfiguration.class)
@Timeout(value = 90, unit = TimeUnit.SECONDS)
public class ProjectMembershipConcurrencyIntegrationTests extends PostgreSqlIntegrationTestSupport {

    private static final Duration WORKER_READY_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration LOCK_WAIT_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration RESULT_TIMEOUT = Duration.ofSeconds(25);
    private static final Duration SHUTDOWN_TIMEOUT = Duration.ofSeconds(30);
    private static final Duration POLL_INTERVAL = Duration.ofMillis(25);

    private static final String EXPECTED_DATABASE = "dbops_concurrency_test";

    @Autowired
    private ProjectMemberService memberService;

    @Autowired
    private ProjectMemberRepository memberRepository;

    @Autowired
    private ProjectMembershipTestFixture testFixture;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private JdbcClient jdbcClient;

    private ProjectMembershipFixture fixture;

    private ExecutorService executor;

    @BeforeEach
    void setUp() {

        verifyDatabaseConfiguration();

        fixture = testFixture.create();
        executor = Executors.newFixedThreadPool(2);

        assertActiveAdministratorCount(fixture.projectAId(), 1L);
        assertActiveAdministratorCount(fixture.projectBId(), 1L);
    }

    @AfterEach
    void tearDown() throws InterruptedException {

        try {
            if (executor != null) {
                executor.shutdownNow();

                assertThat(executor.awaitTermination(SHUTDOWN_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)).as("All concurrent database workers must terminate")
                        .isTrue();
            }

            if (fixture != null) {
                testFixture.cleanup(fixture);
            }

        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    // =========================================================
    // C01: Concurrent administrator disabling
    // =========================================================

    @Test
    void concurrentDisableAdministrators_preservesLastAdministrator() {

        prepareSecondAdministrator();

        var first = requireMember(fixture.adminA());
        var second = requireMember(fixture.viewerA());

        var before = snapshotMemberships(fixture.projectAId());
        var beforeB = snapshotMemberships(fixture.projectBId());

        var results = executeConcurrentMutations(new MutationCommand(first.userId(),
                                                                     () -> memberService.updateStatus(fixture.projectAId(),
                                                                                                      first.id(),
                                                                                                      new ProjectMemberStatusRequest(false))),
                                                 new MutationCommand(second.userId(),
                                                                     () -> memberService.updateStatus(fixture.projectAId(),
                                                                                                      second.id(),
                                                                                                      new ProjectMemberStatusRequest(false))));

        assertLastAdministratorPreserved(results);

        var winner = requireSuccessfulMutation(results);

        var expected = before.stream()
                .map(member -> member.userId()
                        .equals(winner.actorId())
                                ? withEnabled(member, false)
                                : member)
                .toList();

        assertMembershipsMatch(fixture.projectAId(), expected);
        assertMembershipsMatch(fixture.projectBId(), beforeB);
    }

    // =========================================================
    // C02: Concurrent administrator demotion
    // =========================================================

    @Test
    void concurrentDemoteAdministrators_preservesLastAdministrator() {

        prepareSecondAdministrator();

        var first = requireMember(fixture.adminA());
        var second = requireMember(fixture.viewerA());

        var before = snapshotMemberships(fixture.projectAId());
        var beforeB = snapshotMemberships(fixture.projectBId());

        var results = executeConcurrentMutations(new MutationCommand(first.userId(),
                                                                     () -> memberService.updateRole(fixture.projectAId(),
                                                                                                    first.id(),
                                                                                                    new ProjectMemberRoleRequest(ProjectRole.DBA))),
                                                 new MutationCommand(second.userId(),
                                                                     () -> memberService.updateRole(fixture.projectAId(),
                                                                                                    second.id(),
                                                                                                    new ProjectMemberRoleRequest(ProjectRole.VIEWER))));

        assertLastAdministratorPreserved(results);

        var winner = requireSuccessfulMutation(results);

        var expected = before.stream()
                .map(member -> {
                    if (!member.userId()
                            .equals(winner.actorId())) {
                        return member;
                    }

                    ProjectRole targetRole = member.userId()
                            .equals(first.userId())
                                    ? ProjectRole.DBA
                                    : ProjectRole.VIEWER;

                    return withRole(member, targetRole);
                })
                .toList();

        assertMembershipsMatch(fixture.projectAId(), expected);
        assertMembershipsMatch(fixture.projectBId(), beforeB);
    }

    // =========================================================
    // C03: Concurrent administrator disabling and demotion
    // =========================================================

    @Test
    void concurrentDisableAndDemote_preservesLastAdministrator() {

        prepareSecondAdministrator();

        var first = requireMember(fixture.adminA());
        var second = requireMember(fixture.viewerA());

        var before = snapshotMemberships(fixture.projectAId());
        var beforeB = snapshotMemberships(fixture.projectBId());

        var results = executeConcurrentMutations(new MutationCommand(first.userId(),
                                                                     () -> memberService.updateStatus(fixture.projectAId(),
                                                                                                      first.id(),
                                                                                                      new ProjectMemberStatusRequest(false))),
                                                 new MutationCommand(second.userId(),
                                                                     () -> memberService.updateRole(fixture.projectAId(),
                                                                                                    second.id(),
                                                                                                    new ProjectMemberRoleRequest(ProjectRole.DBA))));

        assertLastAdministratorPreserved(results);

        var winner = requireSuccessfulMutation(results);

        var expected = before.stream()
                .map(member -> {
                    if (!member.userId()
                            .equals(winner.actorId())) {
                        return member;
                    }

                    return member.userId()
                            .equals(first.userId())
                                    ? withEnabled(member, false)
                                    : withRole(member, ProjectRole.DBA);
                })
                .toList();

        assertMembershipsMatch(fixture.projectAId(), expected);
        assertMembershipsMatch(fixture.projectBId(), beforeB);
    }

    // =========================================================
    // C04: Concurrent duplicate membership insertion
    // =========================================================

    @Test
    void concurrentAddSameMember_createsExactlyOneMembership() {

        var before = snapshotMemberships(fixture.projectAId());
        var beforeB = snapshotMemberships(fixture.projectBId());

        var results = executeConcurrentMutations(new MutationCommand(fixture.adminA(),
                                                                     () -> memberService.addMember(fixture.projectAId(),
                                                                                                   new ProjectMemberRequest(fixture.nonMember(),
                                                                                                                            ProjectRole.VIEWER))),
                                                 new MutationCommand(fixture.adminA(),
                                                                     () -> memberService.addMember(fixture.projectAId(),
                                                                                                   new ProjectMemberRequest(fixture.nonMember(),
                                                                                                                            ProjectRole.DBA))));

        assertThat(results).extracting(MutationResult::outcome)
                .containsExactlyInAnyOrder(MutationOutcome.SUCCESS, MutationOutcome.DUPLICATE_MEMBERSHIP);

        var after = snapshotMemberships(fixture.projectAId());

        assertThat(after).hasSize(before.size() + 1)
                .containsAll(before);

        assertThat(after.stream()
                .filter(member -> member.userId()
                        .equals(fixture.nonMember()))
                .count()).isEqualTo(1L);

        var inserted = requireMember(fixture.nonMember());

        assertThat(inserted.projectId()).isEqualTo(fixture.projectAId());

        ProjectRole expectedRole = results.getFirst()
                .outcome() == MutationOutcome.SUCCESS
                        ? ProjectRole.VIEWER
                        : ProjectRole.DBA;

        assertThat(inserted.role()).as("Persisted role must match the successful insertion command")
                .isEqualTo(expectedRole);

        assertThat(inserted.enabled()).isTrue();

        assertThat(inserted.createdBy()).isEqualTo(fixture.adminA());

        assertThat(inserted.createdAt()).isNotNull();

        assertActiveAdministratorCount(fixture.projectAId(), 1L);
        assertMembershipsMatch(fixture.projectBId(), beforeB);
    }

    // =========================================================
    // C05: Authorization revocation vs. membership insertion
    // =========================================================

    @Test
    void concurrentRevocationAndAddMember_rejectsUnauthorizedInsertion() {

        prepareSecondAdministrator();

        var before = snapshotMemberships(fixture.projectAId());
        var beforeB = snapshotMemberships(fixture.projectBId());

        var result = executeMutationAfterRevocation(() -> memberService.addMember(fixture.projectAId(),
                                                                                  new ProjectMemberRequest(fixture.nonMember(),
                                                                                                           ProjectRole.VIEWER)));

        assertThat(result.outcome()).isEqualTo(MutationOutcome.ACCESS_DENIED);

        assertThat(memberRepository.findByProjectIdAndUserId(fixture.projectAId(), fixture.nonMember())).isEmpty();

        assertOnlyAdministratorRevocationApplied(before);
        assertMembershipsMatch(fixture.projectBId(), beforeB);
    }

    // =========================================================
    // C06: Authorization revocation vs. role update
    // =========================================================

    @Test
    void concurrentRevocationAndUpdateRole_rejectsUnauthorizedUpdate() {

        prepareSecondAdministrator();

        var target = requireMember(fixture.dbaA());

        var before = snapshotMemberships(fixture.projectAId());
        var beforeB = snapshotMemberships(fixture.projectBId());

        var result = executeMutationAfterRevocation(() -> memberService.updateRole(fixture.projectAId(),
                                                                                   target.id(),
                                                                                   new ProjectMemberRoleRequest(ProjectRole.PROJECT_ADMIN)));

        assertThat(result.outcome()).isEqualTo(MutationOutcome.ACCESS_DENIED);

        assertThat(requireMember(fixture.dbaA())).isEqualTo(target);

        assertOnlyAdministratorRevocationApplied(before);
        assertMembershipsMatch(fixture.projectBId(), beforeB);
    }

    // =========================================================
    // C07: Authorization revocation vs. status update
    // =========================================================

    @Test
    void concurrentRevocationAndUpdateStatus_rejectsUnauthorizedUpdate() {

        prepareSecondAdministrator();

        var target = requireMember(fixture.dbaA());

        var before = snapshotMemberships(fixture.projectAId());
        var beforeB = snapshotMemberships(fixture.projectBId());

        var result = executeMutationAfterRevocation(() -> memberService.updateStatus(fixture.projectAId(), target.id(), new ProjectMemberStatusRequest(false)));

        assertThat(result.outcome()).isEqualTo(MutationOutcome.ACCESS_DENIED);

        assertThat(requireMember(fixture.dbaA())).isEqualTo(target);

        assertOnlyAdministratorRevocationApplied(before);
        assertMembershipsMatch(fixture.projectBId(), beforeB);
    }

    // =========================================================
    // C08: Independent project-level locking
    // =========================================================

    @Test
    void concurrentMutationsAcrossProjects_useIndependentLocks() {

        var beforeA = snapshotMemberships(fixture.projectAId());
        var beforeB = snapshotMemberships(fixture.projectBId());

        transactionTemplate.executeWithoutResult(status -> {
            configureTransactionTimeouts();

            memberRepository.lockProject(fixture.projectAId());

            var ready = new CountDownLatch(1);
            var workerPids = new ConcurrentLinkedQueue<Integer>();

            var future = executor.submit(createWorker(new MutationCommand(fixture.adminB(),
                                                                          () -> memberService.addMember(fixture.projectBId(),
                                                                                                        new ProjectMemberRequest(fixture.nonMember(),
                                                                                                                                 ProjectRole.VIEWER))),
                                                      ready,
                                                      workerPids));

            awaitWorkers(ready);

            var result = awaitResult(future, Duration.ofSeconds(5));

            assertThat(result.outcome()).as("Project B must commit while Project A remains locked")
                    .isEqualTo(MutationOutcome.SUCCESS);

            assertMembershipsMatch(fixture.projectAId(), beforeA);

            assertThat(memberRepository.findByProjectIdAndUserId(fixture.projectBId(), fixture.nonMember())).isPresent();
        });

        var afterB = snapshotMemberships(fixture.projectBId());

        assertThat(afterB).hasSize(beforeB.size() + 1)
                .containsAll(beforeB);

        var inserted = requireMember(fixture.projectBId(), fixture.nonMember());

        assertThat(inserted.role()).isEqualTo(ProjectRole.VIEWER);

        assertThat(inserted.enabled()).isTrue();

        assertThat(inserted.createdBy()).isEqualTo(fixture.adminB());

        assertMembershipsMatch(fixture.projectAId(), beforeA);

        assertActiveAdministratorCount(fixture.projectAId(), 1L);
        assertActiveAdministratorCount(fixture.projectBId(), 1L);
    }

    // =========================================================
    // C09: Administrator disabling wins over demotion
    // =========================================================

    @Test
    void concurrentDisableAndDemote_whenDisableWins_preservesLastAdministrator() {

        prepareSecondAdministrator();

        var first = requireMember(fixture.adminA());
        var second = requireMember(fixture.viewerA());

        var beforeA = snapshotMemberships(fixture.projectAId());
        var beforeB = snapshotMemberships(fixture.projectBId());

        var disableCommand = new MutationCommand(first.userId(),
                                                 () -> memberService.updateStatus(fixture.projectAId(), first.id(), new ProjectMemberStatusRequest(false)));

        var demoteCommand = new MutationCommand(second.userId(),
                                                () -> memberService.updateRole(fixture.projectAId(),
                                                                               second.id(),
                                                                               new ProjectMemberRoleRequest(ProjectRole.DBA)));

        var results = executeOrderedConcurrentMutations(disableCommand, demoteCommand);

        assertThat(results).containsExactly(new MutationResult(first.userId(),
                                                               MutationOutcome.SUCCESS),
                                            new MutationResult(second.userId(),
                                                               MutationOutcome.LAST_ADMINISTRATOR));

        assertLastAdministratorPreserved(results);

        var expected = beforeA.stream()
                .map(member -> member.id()
                        .equals(first.id())
                                ? withEnabled(member, false)
                                : member)
                .toList();

        assertMembershipsMatch(fixture.projectAId(), expected);
        assertMembershipsMatch(fixture.projectBId(), beforeB);
    }

    // =========================================================
    // C10: Administrator demotion wins over disabling
    // =========================================================

    @Test
    void concurrentDisableAndDemote_whenDemoteWins_preservesLastAdministrator() {

        prepareSecondAdministrator();

        var first = requireMember(fixture.adminA());
        var second = requireMember(fixture.viewerA());

        var beforeA = snapshotMemberships(fixture.projectAId());
        var beforeB = snapshotMemberships(fixture.projectBId());

        var disableCommand = new MutationCommand(first.userId(),
                                                 () -> memberService.updateStatus(fixture.projectAId(), first.id(), new ProjectMemberStatusRequest(false)));

        var demoteCommand = new MutationCommand(second.userId(),
                                                () -> memberService.updateRole(fixture.projectAId(),
                                                                               second.id(),
                                                                               new ProjectMemberRoleRequest(ProjectRole.DBA)));

        var results = executeOrderedConcurrentMutations(demoteCommand, disableCommand);

        assertThat(results).containsExactly(new MutationResult(second.userId(),
                                                               MutationOutcome.SUCCESS),
                                            new MutationResult(first.userId(),
                                                               MutationOutcome.LAST_ADMINISTRATOR));

        assertLastAdministratorPreserved(results);

        var expected = beforeA.stream()
                .map(member -> member.id()
                        .equals(second.id())
                                ? withRole(member, ProjectRole.DBA)
                                : member)
                .toList();

        assertMembershipsMatch(fixture.projectAId(), expected);
        assertMembershipsMatch(fixture.projectBId(), beforeB);
    }

    // =========================================================
    // Concurrent execution infrastructure
    // =========================================================

    private List<MutationResult> executeConcurrentMutations(MutationCommand firstCommand,
                                                            MutationCommand secondCommand) {

        var ready = new CountDownLatch(2);
        var workerPids = new ConcurrentLinkedQueue<Integer>();

        var firstFuture = new AtomicReference<Future<MutationResult>>();
        var secondFuture = new AtomicReference<Future<MutationResult>>();

        transactionTemplate.executeWithoutResult(status -> {
            configureTransactionTimeouts();

            memberRepository.lockProject(fixture.projectAId());

            int coordinatorPid = currentBackendPid();

            firstFuture.set(executor.submit(createWorker(firstCommand, ready, workerPids)));

            secondFuture.set(executor.submit(createWorker(secondCommand, ready, workerPids)));

            awaitWorkers(ready);

            awaitDatabaseLockContention(List.copyOf(workerPids), coordinatorPid, 2);
        });

        return List.of(awaitResult(firstFuture.get(), RESULT_TIMEOUT), awaitResult(secondFuture.get(), RESULT_TIMEOUT));
    }

    private List<MutationResult> executeOrderedConcurrentMutations(MutationCommand winningCommand,
                                                                   MutationCommand losingCommand) {

        var ready = new CountDownLatch(1);
        var workerPids = new ConcurrentLinkedQueue<Integer>();

        var losingFuture = new AtomicReference<Future<MutationResult>>();

        transactionTemplate.executeWithoutResult(status -> {
            configureTransactionTimeouts();

            memberRepository.lockProject(fixture.projectAId());

            int coordinatorPid = currentBackendPid();

            losingFuture.set(executor.submit(createWorker(losingCommand, ready, workerPids)));

            awaitWorkers(ready);

            awaitDatabaseLockContention(List.copyOf(workerPids), coordinatorPid, 1);

            assertThat(losingFuture.get()
                    .isDone()).as("Losing mutation must remain blocked")
                    .isFalse();

            runAuthenticated(winningCommand.actorId(), winningCommand.mutation());

            assertActiveAdministratorCount(fixture.projectAId(), 1L);

            assertThat(losingFuture.get()
                    .isDone()).as("Losing mutation must remain blocked until commit")
                    .isFalse();
        });

        var winner = new MutationResult(winningCommand.actorId(),
                                        MutationOutcome.SUCCESS);

        var loser = awaitResult(losingFuture.get(), RESULT_TIMEOUT);

        return List.of(winner, loser);
    }

    private MutationResult executeMutationAfterRevocation(Runnable mutation) {

        var administrator = requireMember(fixture.adminA());

        var ready = new CountDownLatch(1);
        var workerPids = new ConcurrentLinkedQueue<Integer>();

        var future = new AtomicReference<Future<MutationResult>>();

        transactionTemplate.executeWithoutResult(status -> {
            configureTransactionTimeouts();

            memberRepository.lockProject(fixture.projectAId());

            int coordinatorPid = currentBackendPid();

            future.set(executor.submit(createWorker(new MutationCommand(fixture.adminA(),
                                                                        mutation), ready, workerPids)));

            awaitWorkers(ready);

            awaitDatabaseLockContention(List.copyOf(workerPids), coordinatorPid, 1);

            runAuthenticated(fixture.viewerA(),
                             () -> memberService.updateStatus(fixture.projectAId(), administrator.id(), new ProjectMemberStatusRequest(false)));

            assertThat(requireMember(fixture.adminA()).enabled()).isFalse();

            assertActiveAdministratorCount(fixture.projectAId(), 1L);
        });

        return awaitResult(future.get(), RESULT_TIMEOUT);
    }

    private Callable<MutationResult> createWorker(MutationCommand command,
                                                  CountDownLatch ready,
                                                  ConcurrentLinkedQueue<Integer> workerPids) {

        return () -> {
            authenticate(command.actorId());

            try {
                transactionTemplate.executeWithoutResult(status -> {
                    configureTransactionTimeouts();

                    workerPids.add(currentBackendPid());

                    ready.countDown();

                    command.mutation()
                            .run();
                });

                return new MutationResult(command.actorId(),
                                          MutationOutcome.SUCCESS);

            } catch (LastProjectAdministratorException ex) {

                return new MutationResult(command.actorId(),
                                          MutationOutcome.LAST_ADMINISTRATOR);

            } catch (ProjectMemberAlreadyExistsException ex) {

                return new MutationResult(command.actorId(),
                                          MutationOutcome.DUPLICATE_MEMBERSHIP);

            } catch (AccessDeniedException ex) {

                return new MutationResult(command.actorId(),
                                          MutationOutcome.ACCESS_DENIED);

            } finally {
                SecurityContextHolder.clearContext();
            }
        };
    }

    private void awaitWorkers(CountDownLatch ready) {

        try {
            assertThat(ready.await(WORKER_READY_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)).as("All workers must start independent transactions")
                    .isTrue();

        } catch (InterruptedException ex) {

            Thread.currentThread()
                    .interrupt();

            throw new AssertionError("Interrupted while waiting for database workers",
                                     ex);
        }
    }

    private void awaitDatabaseLockContention(List<Integer> workerPids,
                                             int coordinatorPid,
                                             int expectedWorkers) {

        assertThat(workerPids).hasSize(expectedWorkers)
                .doesNotHaveDuplicates()
                .doesNotContain(coordinatorPid);

        long deadline = System.nanoTime() + LOCK_WAIT_TIMEOUT.toNanos();

        while (System.nanoTime() < deadline) {

            clearStatisticsSnapshot();

            Long blockedWorkers = jdbcClient.sql("""
                                                 WITH RECURSIVE lock_chain(
                                                     worker_pid,
                                                     blocker_pid
                                                 ) AS (
                                                     SELECT activity.pid,
                                                            blocker.pid
                                                     FROM pg_stat_activity activity
                                                     CROSS JOIN LATERAL
                                                         unnest(pg_blocking_pids(activity.pid))
                                                         AS blocker(pid)
                                                     WHERE activity.pid IN (:workerPids)

                                                     UNION

                                                     SELECT chain.worker_pid,
                                                            blocker.pid
                                                     FROM lock_chain chain
                                                     CROSS JOIN LATERAL
                                                         unnest(pg_blocking_pids(chain.blocker_pid))
                                                         AS blocker(pid)
                                                 )
                                                 SELECT COUNT(DISTINCT worker_pid)
                                                 FROM lock_chain
                                                 WHERE blocker_pid = :coordinatorPid
                                                 """)
                    .param("workerPids", workerPids)
                    .param("coordinatorPid", coordinatorPid)
                    .query(Long.class)
                    .single();

            if (blockedWorkers == expectedWorkers) {
                return;
            }

            LockSupport.parkNanos(POLL_INTERVAL.toNanos());

            if (Thread.currentThread()
                    .isInterrupted()) {
                throw new AssertionError("Interrupted while checking PostgreSQL lock contention");
            }
        }

        throw new AssertionError("Expected %d workers blocked by coordinator PID %d, worker PIDs: %s".formatted(expectedWorkers, coordinatorPid, workerPids));
    }

    private static <T> T awaitResult(Future<T> future,
                                     Duration timeout) {

        try {
            return future.get(timeout.toMillis(), TimeUnit.MILLISECONDS);

        } catch (InterruptedException ex) {

            future.cancel(true);

            Thread.currentThread()
                    .interrupt();

            throw new AssertionError("Interrupted while waiting for concurrent mutation",
                                     ex);

        } catch (TimeoutException ex) {

            future.cancel(true);

            throw new AssertionError("Concurrent mutation exceeded timeout: " + timeout,
                                     ex);

        } catch (ExecutionException ex) {

            throw new AssertionError("Unexpected concurrent mutation failure",
                                     ex.getCause());
        }
    }

    // =========================================================
    // PostgreSQL transaction helpers
    // =========================================================

    private void verifyDatabaseConfiguration() {

        String database = jdbcClient.sql("SELECT current_database()")
                .query(String.class)
                .single();

        assertThat(database).as("Concurrency tests must use the isolated test database")
                .isEqualTo(EXPECTED_DATABASE);

        String isolation = jdbcClient.sql("SHOW transaction_isolation")
                .query(String.class)
                .single();

        assertThat(isolation).as("Authorization rechecks require READ COMMITTED isolation")
                .isEqualToIgnoringCase("read committed");
    }

    private void configureTransactionTimeouts() {

        String isolation = jdbcClient.sql("SHOW transaction_isolation")
                .query(String.class)
                .single();

        assertThat(isolation).as("Active transaction must use READ COMMITTED isolation")
                .isEqualToIgnoringCase("read committed");

        jdbcClient.sql("SET LOCAL lock_timeout = '15s'")
                .update();

        jdbcClient.sql("SET LOCAL statement_timeout = '20s'")
                .update();
    }

    private int currentBackendPid() {

        return jdbcClient.sql("SELECT pg_backend_pid()")
                .query(Integer.class)
                .single();
    }

    private void clearStatisticsSnapshot() {

        jdbcClient.sql("SELECT pg_stat_clear_snapshot()")
                .query((rs,
                        rowNum) -> Boolean.TRUE)
                .single();
    }

    // =========================================================
    // Authentication helpers
    // =========================================================

    private static void authenticate(String userId) {

        var context = SecurityContextHolder.createEmptyContext();

        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(userId, null, List.of()));

        SecurityContextHolder.setContext(context);
    }

    private static void runAuthenticated(String userId,
                                         Runnable operation) {

        var previousContext = SecurityContextHolder.getContext();

        authenticate(userId);

        try {
            operation.run();

        } finally {
            SecurityContextHolder.setContext(previousContext);
        }
    }

    // =========================================================
    // Fixture preparation
    // =========================================================

    private void prepareSecondAdministrator() {

        var member = requireMember(fixture.viewerA());

        runAuthenticated(fixture.adminA(),
                         () -> memberService.updateRole(fixture.projectAId(), member.id(), new ProjectMemberRoleRequest(ProjectRole.PROJECT_ADMIN)));

        var administrator = requireMember(fixture.viewerA());

        assertThat(administrator.role()).isEqualTo(ProjectRole.PROJECT_ADMIN);

        assertThat(administrator.enabled()).isTrue();

        assertActiveAdministratorCount(fixture.projectAId(), 2L);
    }

    private ProjectMember requireMember(String userId) {

        return requireMember(fixture.projectAId(), userId);
    }

    private ProjectMember requireMember(String projectId,
                                        String userId) {

        return memberRepository.findByProjectIdAndUserId(projectId, userId)
                .orElseThrow(() -> new AssertionError("Expected membership does not exist: projectId=%s, userId=%s".formatted(projectId, userId)));
    }

    private List<ProjectMember> snapshotMemberships(String projectId) {

        return List.copyOf(memberRepository.findByProjectId(projectId));
    }

    // =========================================================
    // Database assertions
    // =========================================================

    private void assertLastAdministratorPreserved(List<MutationResult> results) {

        assertThat(results).extracting(MutationResult::outcome)
                .containsExactlyInAnyOrder(MutationOutcome.SUCCESS, MutationOutcome.LAST_ADMINISTRATOR);

        assertActiveAdministratorCount(fixture.projectAId(), 1L);
        assertActiveAdministratorCount(fixture.projectBId(), 1L);
    }

    private void assertOnlyAdministratorRevocationApplied(List<ProjectMember> before) {

        var expected = before.stream()
                .map(member -> member.userId()
                        .equals(fixture.adminA())
                                ? withEnabled(member, false)
                                : member)
                .toList();

        assertMembershipsMatch(fixture.projectAId(), expected);

        assertThat(requireMember(fixture.adminA()).enabled()).isFalse();

        var remainingAdministrator = requireMember(fixture.viewerA());

        assertThat(remainingAdministrator.enabled()).isTrue();

        assertThat(remainingAdministrator.role()).isEqualTo(ProjectRole.PROJECT_ADMIN);

        assertActiveAdministratorCount(fixture.projectAId(), 1L);
    }

    private void assertMembershipsMatch(String projectId,
                                        List<ProjectMember> expected) {

        assertThat(memberRepository.findByProjectId(projectId)).as("Membership integrity for project %s", projectId)
                .containsExactlyInAnyOrderElementsOf(expected);
    }

    private void assertActiveAdministratorCount(String projectId,
                                                long expected) {

        assertThat(memberRepository.countActiveAdministrators(projectId)).as("Enabled administrator count for project %s", projectId)
                .isEqualTo(expected);
    }

    private static MutationResult requireSuccessfulMutation(List<MutationResult> results) {

        return results.stream()
                .filter(result -> result.outcome() == MutationOutcome.SUCCESS)
                .findFirst()
                .orElseThrow(() -> new AssertionError("Expected exactly one successful mutation"));
    }

    // =========================================================
    // Expected membership state helpers
    // =========================================================

    private static ProjectMember withEnabled(ProjectMember member,
                                             boolean enabled) {

        return new ProjectMember(member.id(),
                                 member.projectId(),
                                 member.userId(),
                                 member.role(),
                                 enabled,
                                 member.createdBy(),
                                 member.createdAt());
    }

    private static ProjectMember withRole(ProjectMember member,
                                          ProjectRole role) {

        return new ProjectMember(member.id(),
                                 member.projectId(),
                                 member.userId(),
                                 role,
                                 member.enabled(),
                                 member.createdBy(),
                                 member.createdAt());
    }

    // =========================================================
    // Internal test models
    // =========================================================

    private enum MutationOutcome {
        SUCCESS, LAST_ADMINISTRATOR, DUPLICATE_MEMBERSHIP, ACCESS_DENIED
    }

    private record MutationCommand(String actorId,
                                   Runnable mutation) {
    }

    private record MutationResult(String actorId,
                                  MutationOutcome outcome) {
    }
}
