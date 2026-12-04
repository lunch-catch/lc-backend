package com.launchcatch.ops.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

import com.launchcatch.ops.scheduler.BatchJobRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class DailyBundleMetricsTest {

    private static final LocalDate DATE = LocalDate.of(2026, 10, 6);

    @Mock
    private BatchExecutionService executions;

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();

    @Mock
    private Clock clock;

    private DailyBundleMetrics metrics;

    @BeforeEach
    void setUp() {
        metrics = new DailyBundleMetrics(executions, clock, registry);
    }

    private void nowIs(String time) {
        nowIs(DATE, time);
    }

    private void nowIs(LocalDate date, String time) {
        when(clock.instant()).thenReturn(Instant.parse(date + "T" + time + "+09:00"));
        when(clock.getZone()).thenReturn(ZoneId.of("Asia/Seoul"));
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
    @DisplayName("마감 전에도 오늘 묶음이 FAILED 면 1 이다")
    void 실패한_묶음은_1이다() {
        nowIs("00:03:00");
        when(executions.businessDate()).thenReturn(DATE);
        when(executions.isFailed(BatchJobRegistry.BUNDLE, DATE)).thenReturn(true);

        metrics.refresh();

        assertThat(failed()).isEqualTo(1);
    }

    // 묶음은 00:10 전에 끝나야 한다. 그때까지는 도는 중이거나 아직 시작하지 않은 것이 정상이다.
    @ParameterizedTest(name = "{0} 이면 {1}")
    @DisplayName("끝나지 않은 묶음은 00:10 부터 1 이다")
    @CsvSource({"00:00:00, 0", "00:09:59, 0", "00:10:00, 1", "13:00:00, 1"})
    void 마감이_지나도_끝나지_않으면_1이다(String time, int expected) {
        nowIs(time);
        when(executions.businessDate()).thenReturn(DATE);
        lenient().when(executions.isUnfinished(BatchJobRegistry.BUNDLE, DATE)).thenReturn(true);

        metrics.refresh();

        assertThat(failed()).isEqualTo(expected);
    }

    @Test
    @DisplayName("마감 뒤에 다시 돌린 묶음은 성공해야 0 으로 돌아온다")
    void 다시_돌려_성공하면_0이다() {
        nowIs("09:00:00");
        when(executions.businessDate()).thenReturn(DATE);
        when(executions.isUnfinished(BatchJobRegistry.BUNDLE, DATE)).thenReturn(true, false);
        metrics.refresh();

        metrics.refresh();

        assertThat(failed()).isZero();
    }

    @Test
    @DisplayName("영업일이 바뀌면 전날의 실패를 보지 않는다")
    void 영업일이_바뀌면_0이다() {
        LocalDate yesterday = DATE.minusDays(1);
        nowIs(yesterday, "23:59:59");
        when(executions.businessDate()).thenReturn(yesterday, DATE);
        when(executions.isUnfinished(BatchJobRegistry.BUNDLE, yesterday)).thenReturn(true);
        metrics.refresh();
        assertThat(failed()).isEqualTo(1);

        nowIs("00:00:00");
        metrics.refresh();

        assertThat(failed()).isZero();
    }

    // 읽지 못한 것을 0 으로 쓰면 DB 가 흔들릴 때마다 고치지 않은 실패가 해소된 것으로 보인다.
    @Test
    @DisplayName("상태를 읽지 못하면 앞의 값을 두고 예외를 올린다")
    void 읽지_못하면_앞의_값이다() {
        nowIs("09:00:00");
        when(executions.businessDate()).thenReturn(DATE);
        when(executions.isUnfinished(BatchJobRegistry.BUNDLE, DATE))
                .thenReturn(true)
                .thenThrow(new IllegalStateException("DB 오류"));
        metrics.refresh();

        assertThatThrownBy(() -> metrics.refresh()).isInstanceOf(IllegalStateException.class);

        assertThat(failed()).isEqualTo(1);
    }
}
