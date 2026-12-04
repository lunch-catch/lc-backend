package com.lunchcatch.ops;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;

import com.lunchcatch.ops.job.DailyJobScheduler;
import com.lunchcatch.ops.repository.BatchExecutionLogRepository;
import com.lunchcatch.ops.scheduler.BatchAlert;
import com.lunchcatch.ops.scheduler.BatchJobRegistry;
import com.lunchcatch.ops.scheduler.BatchServerId;
import com.lunchcatch.ops.scheduler.DailyJob;
import com.lunchcatch.ops.service.BatchExecutionService;
import com.lunchcatch.ops.service.BatchJobRunner;
import com.lunchcatch.ops.service.DailyBundleMetrics;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;

/*
 * 단계가 실패하는 순간 DB 가 끊겨 실패도 재실행도 기록하지 못한 묶음이 DB 가 돌아온 뒤 다시 도는지 본다(#1510).
 *
 * 저장소만 감싸 기록하는 호출을 연결 오류로 실패시키고 나머지는 실제 MySQL 로 보낸다. 진짜 DB 를 끊지는 않는다.
 */
class BatchAbandonedExecutionIntegrationTest extends AbstractOpsIntegrationTest {

    private static final String BUNDLE = BatchJobRegistry.BUNDLE;
    private static final String FIRST = "OPS_TEST_FIRST";
    private static final String SECOND = "OPS_TEST_SECOND";

    @Autowired
    private BatchExecutionLogRepository realLogs;

    @Autowired
    private BatchAlert alert;

    @Autowired
    private Clock clock;

    @Autowired
    private JdbcTemplate jdbc;

    private final List<String> ran = new ArrayList<>();
    private boolean disconnected;
    private LocalDate today;

    @BeforeEach
    void setUp() {
        today = LocalDate.now(clock);
        jdbc.update("DELETE FROM batch_execution_log");
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM batch_execution_log");
    }

    @Test
    @DisplayName("배치 서버가 한 대여도 DB 가 돌아오면 돌다 만 묶음을 스스로 다시 집는다")
    void 혼자서도_다시_집는다() {
        Server server = new Server("batch-1");
        server.breakDuringSecondStep();
        assertThat(statusOf(BUNDLE)).isEqualTo("RUNNING");
        assertThat(statusOf(SECOND)).isEqualTo("RUNNING");

        server.reconnect();
        server.scheduler.sendHeartbeat();
        server.scheduler.takeOverStale();

        assertThat(statusOf(BUNDLE)).isEqualTo("SUCCESS");
        assertThat(statusOf(SECOND)).isEqualTo("SUCCESS");
        assertThat(ran).containsExactly(FIRST, SECOND, SECOND);
    }

    @Test
    @DisplayName("돌다 만 묶음을 다른 서버가 집어도 실패한 단계부터 이어서 끝낸다")
    void 다른_서버가_집는다() {
        Server broken = new Server("batch-1");
        Server healthy = new Server("batch-2");
        broken.breakDuringSecondStep();

        broken.reconnect();
        broken.scheduler.sendHeartbeat();
        healthy.scheduler.takeOverStale();
        broken.scheduler.takeOverStale();

        assertThat(statusOf(BUNDLE)).isEqualTo("SUCCESS");
        assertThat(ownerOf(BUNDLE)).isEqualTo("batch-2");
        assertThat(ran).containsExactly(FIRST, SECOND, SECOND);
    }

    @Test
    @DisplayName("돌고 있는 묶음은 생존 신호를 보내도 내놓지 않아 아무도 집지 못한다")
    void 돌고_있는_묶음은_내놓지_않는다() {
        Server running = new Server("batch-1");
        Server other = new Server("batch-2");
        running.executions.claim(BUNDLE, today);

        running.scheduler.sendHeartbeat();
        other.scheduler.takeOverStale();
        running.scheduler.takeOverStale();

        assertThat(statusOf(BUNDLE)).isEqualTo("RUNNING");
        assertThat(ownerOf(BUNDLE)).isEqualTo("batch-1");
        assertThat(ran).isEmpty();
    }

    private String statusOf(String jobName) {
        return jdbc.queryForObject("SELECT status FROM batch_execution_log WHERE job_name = ? AND business_date = ?",
                String.class, jobName, today);
    }

    private String ownerOf(String jobName) {
        return jdbc.queryForObject("SELECT owner_id FROM batch_execution_log WHERE job_name = ? AND business_date = ?",
                String.class, jobName, today);
    }

    private DailyJob step(String name) {
        return new DailyJob() {
            @Override
            public String jobName() {
                return name;
            }

            @Override
            public void run(LocalDate businessDate) {
                ran.add(name);
                if (disconnected && SECOND.equals(name)) {
                    throw new DataAccessResourceFailureException("연결이 끊겼다");
                }
            }
        };
    }

    // 식별자가 다른 배치 서버 한 대다. 저장소를 따로 감싸 이 서버의 기록만 실패시킨다.
    private final class Server {

        private final BatchExecutionLogRepository logs =
                mock(BatchExecutionLogRepository.class, delegatesTo(realLogs));
        private final BatchExecutionService executions;
        private final DailyJobScheduler scheduler;

        private Server(String id) {
            List<DailyJob> jobs = List.of(step(FIRST), step(SECOND));
            BatchJobRegistry registry = new BatchJobRegistry(jobs, List.of());
            executions = new BatchExecutionService(logs, alert, clock, new BatchServerId(id));
            scheduler = new DailyJobScheduler(new BatchJobRunner(jobs, registry, executions, attempt -> true),
                    registry, executions, mock(DailyBundleMetrics.class));
        }

        private void breakDuringSecondStep() {
            disconnected = true;
            doThrow(new DataAccessResourceFailureException("연결이 끊겼다")).when(logs)
                    .recordRetry(anyString(), any(), any(), any(), any(), anyInt(), any());
            assertThatThrownBy(scheduler::runDailyBundle).isInstanceOf(DataAccessResourceFailureException.class);
        }

        private void reconnect() {
            disconnected = false;
            reset(logs);
        }
    }
}
