package com.lunchcatch.ops;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;

import com.lunchcatch.ops.entity.BatchExecutionLog;
import com.lunchcatch.ops.job.DailyJobScheduler;
import com.lunchcatch.ops.repository.BatchExecutionLogRepository;
import com.lunchcatch.ops.scheduler.BatchAlert;
import com.lunchcatch.ops.scheduler.BatchJobRegistry;
import com.lunchcatch.ops.scheduler.BatchServerId;
import com.lunchcatch.ops.scheduler.DailyJob;
import com.lunchcatch.ops.service.BatchExecutionMetrics;
import com.lunchcatch.ops.service.BatchExecutionService;
import com.lunchcatch.ops.service.BatchJobRunner;
import com.lunchcatch.ops.service.DailyBundleMetrics;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/*
 * 단계가 실패하는 순간 DB 가 끊겨 실패도 재실행도 기록하지 못한 묶음이 DB 가 돌아온 뒤 다시 도는지 본다(#1510).
 * 00:00 에 DB 가 끊겨 시작하지 못한 묶음이 DB 가 돌아온 뒤 도는지도 본다(#1516).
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

    @Autowired
    private PlatformTransactionManager transactionManager;

    private final List<String> ran = new CopyOnWriteArrayList<>();
    private String brokenStep;
    private Runnable whileSecondRuns = () -> { };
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
        server.breakDuring(SECOND);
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
        broken.breakDuring(SECOND);

        broken.reconnect();
        broken.scheduler.sendHeartbeat();
        healthy.scheduler.takeOverStale();
        broken.scheduler.takeOverStale();

        assertThat(statusOf(BUNDLE)).isEqualTo("SUCCESS");
        assertThat(ownerOf(BUNDLE)).isEqualTo("batch-2");
        assertThat(ran).containsExactly(FIRST, SECOND, SECOND);
    }

    /*
     * 내놓은 것은 커밋됐는데 응답을 잃으면 서버는 내놓지 못한 것으로 안다. 그 서버가 다시 집어 도는 동안
     * 다음 생존 신호가 뒤 단계를 내놓으면 다른 서버가 그 행을 집어 간다.
     */
    @Test
    @DisplayName("내놓은 응답을 잃은 서버가 다시 집어 도는 단계는 다음 생존 신호가 내놓지 않는다")
    void 다시_집어_도는_단계는_내놓지_않는다() {
        Server server = new Server("batch-1");
        Server other = new Server("batch-2");
        server.breakDuring(FIRST);
        server.reconnect();
        server.loseNextReleaseResponse();
        assertThatThrownBy(server.scheduler::sendHeartbeat).isInstanceOf(DataAccessResourceFailureException.class);
        whileSecondRuns = () -> {
            server.scheduler.sendHeartbeat();
            other.scheduler.takeOverStale();
        };

        server.scheduler.takeOverStale();

        assertThat(statusOf(BUNDLE)).isEqualTo("SUCCESS");
        assertThat(statusOf(SECOND)).isEqualTo("SUCCESS");
        assertThat(ownerOf(SECOND)).isEqualTo("batch-1");
        assertThat(ran).containsExactly(FIRST, FIRST, SECOND);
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

    @Test
    @DisplayName("00:00 에 두 서버가 모두 점유하지 못해도 DB 가 돌아오면 한 서버가 묶음을 한 번 돈다")
    void 시작하지_못한_묶음을_한_번_돈다() {
        bundleRanYesterday();
        Server left = new Server("batch-1");
        Server right = new Server("batch-2");
        left.breakAtMidnight();
        right.breakAtMidnight();

        left.reconnect();
        right.reconnect();
        left.scheduler.takeOverStale();
        right.scheduler.takeOverStale();

        assertThat(statusOf(BUNDLE)).isEqualTo("SUCCESS");
        assertThat(ran).containsExactly(FIRST, SECOND);
    }

    // 낮에 빈 DB 로 띄운 환경은 오늘 00:00 에 돌 서버가 없었다
    @Test
    @DisplayName("이전 영업일의 묶음 기록이 없으면 시작하지 않는다")
    void 새로_만든_환경에서는_시작하지_않는다() {
        new Server("batch-1").scheduler.takeOverStale();

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM batch_execution_log", Integer.class)).isZero();
        assertThat(ran).isEmpty();
    }

    /*
     * DB 가 00:00 직후에 돌아오면 이어받기가 묶음을 먼저 집고, 같은 서버의 00:00 작업이 한 번 더 시도한 점유가 뒤에 온다.
     * 그 점유가 걸리면 한 서버가 묶음을 두 번 겹쳐 돈다.
     */
    @Test
    @DisplayName("이어받기가 시작한 묶음은 같은 서버의 00:00 작업이 다시 점유하지 못한다")
    void 같은_서버가_겹쳐_돌지_않는다() {
        bundleRanYesterday();
        Server server = new Server("batch-1");
        whileSecondRuns = () -> {
            whileSecondRuns = () -> { };
            server.scheduler.runDailyBundle();
        };

        server.scheduler.takeOverStale();

        assertThat(statusOf(BUNDLE)).isEqualTo("SUCCESS");
        assertThat(ran).containsExactly(FIRST, SECOND);
    }

    @RepeatedTest(20)
    @DisplayName("두 서버의 이어받기와 00:00 작업이 같은 순간에 시작해도 묶음은 한 번만 돈다")
    void 동시에_시작해도_한_번만_돈다() throws Exception {
        bundleRanYesterday();
        CountDownLatch gate = new CountDownLatch(1);
        Server left = new Server("batch-1");
        Server right = new Server("batch-2");

        try (ExecutorService pool = Executors.newFixedThreadPool(4)) {
            List<Future<?>> all = new ArrayList<>();
            for (Runnable start : List.<Runnable>of(left.scheduler::takeOverStale, left.scheduler::runDailyBundle,
                    right.scheduler::takeOverStale, right.scheduler::runDailyBundle)) {
                all.add(pool.submit(() -> {
                    gate.await();
                    start.run();
                    return null;
                }));
            }
            gate.countDown();
            for (Future<?> one : all) {
                one.get(20, TimeUnit.SECONDS);
            }
        }

        assertThat(statusOf(BUNDLE)).isEqualTo("SUCCESS");
        assertThat(ran).containsExactly(FIRST, SECOND);
    }

    /*
     * 묶음 행과 단계 행이 서로 다른 서버로 갈리면 묶음을 가진 서버가 단계를 시작하지 못해 묶음이 FAILED 가 된다.
     * 이어받기의 트랜잭션은 빈의 프록시가 걸어서, 직접 만든 서비스에는 여기서 같은 범위로 건다.
     */
    @RepeatedTest(20)
    @DisplayName("두 서버가 같은 순간에 집어도 묶음과 단계를 한 서버가 함께 가진다")
    void 동시에_집어도_갈리지_않는다() throws Exception {
        for (String jobName : List.of(BUNDLE, SECOND)) {
            realLogs.saveAndFlush(
                    BatchExecutionLog.running(jobName, today, BatchExecutionService.ABANDONED_OWNER));
        }
        CountDownLatch gate = new CountDownLatch(1);

        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<Integer> left = pool.submit(() -> takeOverAfter(gate, new Server("batch-1")));
            Future<Integer> right = pool.submit(() -> takeOverAfter(gate, new Server("batch-2")));
            gate.countDown();

            assertThat(List.of(left.get(20, TimeUnit.SECONDS), right.get(20, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(2, 0);
        }
        assertThat(ownerOf(BUNDLE)).isEqualTo(ownerOf(SECOND));
    }

    private int takeOverAfter(CountDownLatch gate, Server server) throws InterruptedException {
        gate.await();
        return new TransactionTemplate(transactionManager).execute(status -> server.executions.takeOverStale().size());
    }

    private void bundleRanYesterday() {
        jdbc.update("""
                INSERT INTO batch_execution_log
                    (job_name, business_date, status, finished_at, owner_id, created_at, updated_at)
                VALUES (?, ?, 'SUCCESS', NOW(6), 'batch-1', NOW(6), NOW(6))
                """, BUNDLE, today.minusDays(1));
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
                if (name.equals(brokenStep)) {
                    throw new DataAccessResourceFailureException("연결이 끊겼다");
                }
                if (SECOND.equals(name)) {
                    whileSecondRuns.run();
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
                    registry, executions, mock(DailyBundleMetrics.class), mock(BatchExecutionMetrics.class));
        }

        private void breakDuring(String step) {
            brokenStep = step;
            doThrow(new DataAccessResourceFailureException("연결이 끊겼다")).when(logs)
                    .recordRetry(anyString(), any(), any(), any(), any(), anyInt(), any());
            assertThatThrownBy(scheduler::runDailyBundle).isInstanceOf(DataAccessResourceFailureException.class);
        }

        private void breakAtMidnight() {
            doThrow(new DataAccessResourceFailureException("연결이 끊겼다")).when(logs)
                    .upsertClaim(anyString(), any(), anyString(), any());
            assertThatThrownBy(scheduler::runDailyBundle).isInstanceOf(DataAccessResourceFailureException.class);
        }

        private void loseNextReleaseResponse() {
            doAnswer(call -> {
                call.getMethod().invoke(realLogs, call.getArguments());
                throw new DataAccessResourceFailureException("응답을 잃었다");
            }).doAnswer(delegatesTo(realLogs)).when(logs).release(any(), any(), any(), any(), any());
        }

        private void reconnect() {
            brokenStep = null;
            reset(logs);
        }
    }
}
