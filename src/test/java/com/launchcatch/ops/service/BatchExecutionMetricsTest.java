package com.launchcatch.ops.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import com.launchcatch.ops.scheduler.BatchJobRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class BatchExecutionMetricsTest {

    private static final String PREPARE = "COUPON_PREPARE";
    private static final String RETENTION = "EVENT_LOG_RETENTION";
    private static final Set<String> JOBS = Set.of(PREPARE, RETENTION);

    @Mock
    private BatchExecutionService executions;

    @Mock
    private BatchJobRegistry jobs;

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();

    private BatchExecutionMetrics metrics;

    @BeforeEach
    void setUp() {
        when(jobs.standaloneJobNames()).thenReturn(JOBS);
        metrics = new BatchExecutionMetrics(executions, jobs, registry);
    }

    private double failed(String jobName) {
        return registry.get("batch_execution_failed").tag("job_name", jobName).gauge().value();
    }

    @Test
    @DisplayName("읽기 전에도 묶음 밖 작업마다 0 으로 있다")
    void 읽기_전에는_0이다() {
        assertThat(failed(PREPARE)).isZero();
        assertThat(failed(RETENTION)).isZero();
    }

    @Test
    @DisplayName("가장 최근 실행이 실패한 작업만 1 이다")
    void 실패한_작업만_1이다() {
        when(executions.findLatestFailed(JOBS)).thenReturn(Set.of(PREPARE));

        metrics.refresh();

        assertThat(failed(PREPARE)).isEqualTo(1);
        assertThat(failed(RETENTION)).isZero();
    }

    @Test
    @DisplayName("다시 돌려 성공하면 0 으로 돌아온다")
    void 다시_돌려_성공하면_0이다() {
        when(executions.findLatestFailed(JOBS)).thenReturn(Set.of(PREPARE), Set.of());
        metrics.refresh();

        metrics.refresh();

        assertThat(failed(PREPARE)).isZero();
    }

    // 읽지 못한 것을 0 으로 쓰면 DB 가 흔들릴 때마다 고치지 않은 실패가 해소된 것으로 보인다.
    @Test
    @DisplayName("이력을 읽지 못하면 앞의 값을 두고 예외를 올린다")
    void 읽지_못하면_앞의_값이다() {
        when(executions.findLatestFailed(JOBS))
                .thenReturn(Set.of(PREPARE))
                .thenThrow(new IllegalStateException("DB 오류"));
        metrics.refresh();

        assertThatThrownBy(() -> metrics.refresh()).isInstanceOf(IllegalStateException.class);

        assertThat(failed(PREPARE)).isEqualTo(1);
    }
}
