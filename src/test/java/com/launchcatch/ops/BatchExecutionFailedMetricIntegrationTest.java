package com.launchcatch.ops;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.launchcatch.auth.CustomUserDetails;
import com.launchcatch.auth.Role;
import com.launchcatch.ops.job.DailyJobScheduler;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.LocalDate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

/*
 * 묶음 밖 작업의 가장 최근 실행이 실패로 남았는지를 실행 이력에서 읽어 지표로 내는지 본다(#1530).
 * 다시 돌린 작업의 실패는 스케줄러를 거치지 않아 스케줄러 지표에 남지 않는다.
 * 이 컨텍스트는 스케줄러가 꺼져 있어 테스트가 생존 신호를 대신 부른다.
 * 이 버전의 수동 재실행은 요청을 받은 서버가 다른 스레드에서 바로 돈다(#1231 전). 그래서 행이 닫히기를 기다린다.
 */
class BatchExecutionFailedMetricIntegrationTest extends AbstractOpsIntegrationTest {

    private static final LocalDate YESTERDAY = LocalDate.of(2031, 9, 1);
    private static final LocalDate TODAY = LocalDate.of(2031, 9, 2);
    private static final Long ADMIN_ID = 9012L;

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private DailyJobScheduler scheduler;
    @Autowired
    private MeterRegistry meters;

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM batch_execution_log WHERE business_date IN (?, ?)", YESTERDAY, TODAY);
        jdbc.update("DELETE FROM audit_log WHERE admin_id = ?", ADMIN_ID);
        // 게이지는 컨텍스트와 함께 남으므로 지운 이력으로 다시 읽어 둔다
        scheduler.sendHeartbeat();
    }

    @Test
    void 다시_돌린_작업이_또_실패하면_1이다() throws Exception {
        insert(TestStandaloneJobs.FAILING, TODAY, "FAILED");

        retry(TestStandaloneJobs.FAILING);
        awaitClosed(TestStandaloneJobs.FAILING);
        scheduler.sendHeartbeat();
        assertThat(failed(TestStandaloneJobs.FAILING)).isEqualTo(1);
    }

    @Test
    void 실패한_작업을_다시_돌려_성공하면_0으로_돌아온다() throws Exception {
        insert(TestStandaloneJobs.COUNTED, TODAY, "FAILED");
        scheduler.sendHeartbeat();
        assertThat(failed(TestStandaloneJobs.COUNTED)).isEqualTo(1);

        retry(TestStandaloneJobs.COUNTED);
        awaitClosed(TestStandaloneJobs.COUNTED);
        scheduler.sendHeartbeat();

        // 다시 도는 동안도 0 이라 성공으로 닫혔는지 함께 본다
        assertThat(executionStatus(TestStandaloneJobs.COUNTED)).isEqualTo("SUCCESS");
        assertThat(failed(TestStandaloneJobs.COUNTED)).isZero();
    }

    @Test
    void 작업마다_가장_최근_영업일만_본다() {
        insert(TestStandaloneJobs.COUNTED, YESTERDAY, "FAILED");
        insert(TestStandaloneJobs.COUNTED, TODAY, "SUCCESS");
        insert(TestStandaloneJobs.UNCOUNTED, YESTERDAY, "FAILED");

        scheduler.sendHeartbeat();

        assertThat(failed(TestStandaloneJobs.COUNTED)).isZero();
        assertThat(failed(TestStandaloneJobs.UNCOUNTED)).isEqualTo(1);
    }

    private double failed(String jobName) {
        return meters.get("batch_execution_failed").tag("job_name", jobName).gauge().value();
    }

    private String executionStatus(String jobName) {
        return jdbc.queryForObject("SELECT status FROM batch_execution_log WHERE job_name = ? AND business_date = ?",
                String.class, jobName, TODAY);
    }

    private void awaitClosed(String jobName) throws InterruptedException {
        long deadline = System.nanoTime() + 10_000_000_000L;
        while ("RUNNING".equals(executionStatus(jobName)) && System.nanoTime() < deadline) {
            Thread.sleep(20);
        }
    }

    private void retry(String jobName) throws Exception {
        mvc.perform(post("/v1/admin/batch-executions/" + jobName + "/" + TODAY + ":retry")
                        .with(user(new CustomUserDetails(ADMIN_ID, Role.ADMIN))))
                .andExpect(status().isAccepted());
    }

    private void insert(String jobName, LocalDate businessDate, String status) {
        jdbc.update("""
                INSERT INTO batch_execution_log
                    (job_name, business_date, status, finished_at, failure_reason, owner_id, created_at, updated_at)
                VALUES (?, ?, ?, NOW(6), ?, 'other-batch', NOW(6), NOW(6))
                """, jobName, businessDate, status, "FAILED".equals(status) ? "테스트 실패" : null);
    }
}
