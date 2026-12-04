package com.lunchcatch.ops;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import com.lunchcatch.ops.job.DailyJobScheduler;
import com.lunchcatch.ops.scheduler.BatchJobRegistry;
import com.lunchcatch.ops.scheduler.DailyJob;
import com.lunchcatch.ops.service.BatchExecutionMetrics;
import com.lunchcatch.ops.service.BatchExecutionService;
import com.lunchcatch.ops.service.BatchJobRunner;
import com.lunchcatch.ops.service.DailyBundleMetrics;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/*
 * 실패해도 이어가는 단계가 실패했을 때 묶음이 끝까지 돌고, 관리자가 다시 돌리면 그 단계만 도는지 본다(#1507).
 * 00:00 작업부터 실제 MySQL 의 실행 이력까지 확인한다.
 */
class BatchBundleContinueIntegrationTest extends AbstractOpsIntegrationTest {

    private static final String BUNDLE = BatchJobRegistry.BUNDLE;
    private static final String CONTINUING = "OPS_TEST_CONTINUING";
    private static final String LAST = "OPS_TEST_LAST";

    @Autowired
    private BatchExecutionService executions;

    @Autowired
    private JdbcTemplate jdbc;

    private final List<String> ran = new ArrayList<>();
    private boolean broken = true;
    private LocalDate today;
    private DailyJobScheduler scheduler;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM batch_execution_log");
        today = executions.businessDate();
        List<DailyJob> jobs = List.of(step(CONTINUING, true), step(LAST, false));
        BatchJobRegistry registry = new BatchJobRegistry(jobs, List.of());
        scheduler = new DailyJobScheduler(new BatchJobRunner(jobs, registry, executions, attempt -> true),
                registry, executions, mock(DailyBundleMetrics.class), mock(BatchExecutionMetrics.class));
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM batch_execution_log");
    }

    @Test
    @DisplayName("이어가는 단계가 실패하면 뒤 단계까지 돌고 실패로 닫히며, 다시 돌리면 그 단계만 돌아 성공한다")
    void 끝까지_돌고_실패한_단계만_다시_돈다() {
        assertThatThrownBy(scheduler::runDailyBundle).isInstanceOf(IllegalStateException.class);

        assertThat(ran).containsExactly(CONTINUING, LAST);
        assertThat(statusOf(CONTINUING)).isEqualTo("FAILED");
        assertThat(statusOf(LAST)).isEqualTo("SUCCESS");
        assertThat(statusOf(BUNDLE)).isEqualTo("FAILED");
        assertThat(jdbc.queryForObject("""
                SELECT failure_reason FROM batch_execution_log WHERE job_name = ? AND business_date = ?
                """, String.class, BUNDLE, today)).isEqualTo(CONTINUING + " 단계가 실패했다");

        broken = false;
        assertThat(executions.requestRetry(BUNDLE, today)).isTrue();
        scheduler.takeOverStale();

        assertThat(ran).containsExactly(CONTINUING, LAST, CONTINUING);
        assertThat(statusOf(CONTINUING)).isEqualTo("SUCCESS");
        assertThat(statusOf(BUNDLE)).isEqualTo("SUCCESS");
    }

    private String statusOf(String jobName) {
        return jdbc.queryForObject("SELECT status FROM batch_execution_log WHERE job_name = ? AND business_date = ?",
                String.class, jobName, today);
    }

    private DailyJob step(String name, boolean continuing) {
        return new DailyJob() {
            @Override
            public String jobName() {
                return name;
            }

            @Override
            public void run(LocalDate businessDate) {
                ran.add(name);
                if (continuing && broken) {
                    throw new IllegalStateException("대조하지 못했다");
                }
            }

            @Override
            public boolean continueOnFailure() {
                return continuing;
            }
        };
    }
}
