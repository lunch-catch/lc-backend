package com.lunchcatch.ops.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import com.lunchcatch.ops.scheduler.BatchJobRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.LocalDate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class DailyBundleMetricsTest {

    private static final LocalDate DATE = LocalDate.of(2026, 10, 6);

    @Mock
    private BatchExecutionService executions;

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();

    private DailyBundleMetrics metrics;

    @BeforeEach
    void setUp() {
        metrics = new DailyBundleMetrics(executions, registry);
    }

    private double failed() {
        return registry.get("batch_daily_bundle_failed").gauge().value();
    }

    @Test
    @DisplayName("읽기 전에는 0 이다")
    void 읽기_전에는_0이다() {
        assertThat(failed()).isZero();
    }

    @Test
    @DisplayName("오늘 묶음이 FAILED 면 1 이다")
    void 실패한_묶음은_1이다() {
        when(executions.businessDate()).thenReturn(DATE);
        when(executions.isFailed(BatchJobRegistry.BUNDLE, DATE)).thenReturn(true);

        metrics.refresh();

        assertThat(failed()).isEqualTo(1);
    }

    @Test
    @DisplayName("실패한 묶음을 다시 돌리면 0 으로 돌아온다")
    void 다시_돌리면_0이다() {
        when(executions.businessDate()).thenReturn(DATE);
        when(executions.isFailed(BatchJobRegistry.BUNDLE, DATE)).thenReturn(true, false);
        metrics.refresh();

        metrics.refresh();

        assertThat(failed()).isZero();
    }

    @Test
    @DisplayName("영업일이 바뀌면 전날의 실패를 보지 않는다")
    void 영업일이_바뀌면_0이다() {
        when(executions.businessDate()).thenReturn(DATE, DATE.plusDays(1));
        when(executions.isFailed(BatchJobRegistry.BUNDLE, DATE)).thenReturn(true);
        when(executions.isFailed(BatchJobRegistry.BUNDLE, DATE.plusDays(1))).thenReturn(false);
        metrics.refresh();

        metrics.refresh();

        assertThat(failed()).isZero();
    }

    // 읽지 못한 것을 0 으로 쓰면 DB 가 흔들릴 때마다 고치지 않은 실패가 해소된 것으로 보인다.
    @Test
    @DisplayName("상태를 읽지 못하면 앞의 값을 두고 예외를 올린다")
    void 읽지_못하면_앞의_값이다() {
        when(executions.businessDate()).thenReturn(DATE);
        when(executions.isFailed(BatchJobRegistry.BUNDLE, DATE))
                .thenReturn(true)
                .thenThrow(new IllegalStateException("DB 오류"));
        metrics.refresh();

        assertThatThrownBy(() -> metrics.refresh()).isInstanceOf(IllegalStateException.class);

        assertThat(failed()).isEqualTo(1);
    }
}
