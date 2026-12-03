package com.company.assurance.dbops.catalog;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.company.assurance.dbops.catalog.entity.ActivityRiskClass;
import com.company.assurance.dbops.catalog.entity.MainActivity;
import com.company.assurance.dbops.catalog.entity.SubActivity;
import com.company.assurance.dbops.catalog.repository.ActivityCatalogRepository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Isolated, rollback-only rehearsal using the restricted Oracle runtime user. */
@EnabledIfEnvironmentVariable(named = "DBOPS_CATALOG_ORACLE_REHEARSAL", matches = "true")
class OracleActivityCatalogRehearsalTests {
    @Test
    void catalogQueriesWritesAndAuditWorkOnOracleWithoutCommitting() {
        String password = System.getenv("DBOPS_CATALOG_ORACLE_PASSWORD");
        assertTrue(password != null && !password.isBlank(), "Runtime password required");
        var dataSource = new DriverManagerDataSource("jdbc:oracle:thin:@//127.0.0.1:1523/FREEPDB1",
                                                     "DBOPS_APP_RH",
                                                     password);
        var jdbc = JdbcClient.create(dataSource);
        var repo = new ActivityCatalogRepository(jdbc);
        var transaction = new TransactionTemplate(new JdbcTransactionManager(dataSource));
        String mainId = UUID.randomUUID()
                .toString();
        String subId = UUID.randomUUID()
                .toString();
        String code = "TEST_" + mainId.replace("-", "")
                .toUpperCase(Locale.ROOT);
        Instant now = Instant.now()
                .truncatedTo(ChronoUnit.MICROS);
        transaction.executeWithoutResult(status -> {
            // The session is bound to this transaction. Never perform DML until identity is
            // verified.
            status.setRollbackOnly();
            jdbc.sql("ALTER SESSION SET CURRENT_SCHEMA = DBOPS_META_RH")
                    .update();
            jdbc.sql("""
                     SELECT SYS_CONTEXT('USERENV','SESSION_USER'), SYS_CONTEXT('USERENV','CURRENT_SCHEMA'),
                         SYS_CONTEXT('USERENV','PROXY_USER'), SYS_CONTEXT('USERENV','CON_NAME') FROM dual
                     """)
                    .query((rs,
                            rowNum) -> {
                        assertEquals("DBOPS_APP_RH", rs.getString(1));
                        assertEquals("DBOPS_META_RH", rs.getString(2));
                        assertNull(rs.getString(3));
                        assertEquals("FREEPDB1", rs.getString(4));
                        return true;
                    })
                    .single();
            var main = new MainActivity(mainId,
                                        code,
                                        "Oracle rehearsal",
                                        null,
                                        ActivityRiskClass.STANDARD,
                                        true,
                                        now,
                                        now);
            var sub = new SubActivity(subId,
                                      mainId,
                                      "TEST_SUB",
                                      "Oracle rehearsal",
                                      null,
                                      ActivityRiskClass.LOW,
                                      true,
                                      now,
                                      now);
            repo.insertMain(main);
            assertEquals(main,
                         repo.lockMain(mainId)
                                 .orElseThrow());
            repo.insertSub(sub);
            assertEquals(sub,
                         repo.lockSub(mainId, subId)
                                 .orElseThrow());
            assertEquals(sub,
                         repo.listSub(mainId, false, 0, 10)
                                 .getFirst());
            repo.updateMain(new MainActivity(mainId,
                                             code,
                                             "Updated rehearsal",
                                             null,
                                             ActivityRiskClass.HIGH,
                                             false,
                                             now,
                                             now));
            repo.updateSub(new SubActivity(subId,
                                           mainId,
                                           "TEST_SUB",
                                           "Updated rehearsal",
                                           null,
                                           ActivityRiskClass.STANDARD,
                                           false,
                                           now,
                                           now));
            assertFalse(repo.findMain(mainId)
                    .orElseThrow()
                    .enabled());
            assertFalse(repo.findSub(mainId, subId)
                    .orElseThrow()
                    .enabled());
            assertTrue(repo.listSub(mainId, false, 0, 10)
                    .isEmpty());
            assertEquals(1,
                         repo.listSub(mainId, true, 0, 10)
                                 .size());
            assertTrue(repo.listMain(false, 0, 100)
                    .size() <= 100);
            repo.audit("catalog-oracle-rehearsal", "MAIN_ACTIVITY_UPDATED", null, "ENABLED", "DISABLED", mainId, "STANDARD", "HIGH", now);
        });
        // Independent connection, read only. No DELETE privilege required.
        transaction.executeWithoutResult(status -> {
            status.setRollbackOnly();
            jdbc.sql("ALTER SESSION SET CURRENT_SCHEMA = DBOPS_META_RH")
                    .update();
            assertTrue(repo.findMain(mainId)
                    .isEmpty());
            assertTrue(repo.findSub(mainId, subId)
                    .isEmpty());
        });
    }
}
