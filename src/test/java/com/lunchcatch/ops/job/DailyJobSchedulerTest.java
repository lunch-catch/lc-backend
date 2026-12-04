package com.lunchcatch.ops.job;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.lunchcatch.ops.entity.BatchExecutionLog;
import com.lunchcatch.ops.scheduler.BatchJobRegistry;
import com.lunchcatch.ops.scheduler.BatchJobRegistry.Kind;
import com.lunchcatch.ops.service.BatchExecutionMetrics;
import com.lunchcatch.ops.service.BatchExecutionService;
import com.lunchcatch.ops.service.BatchJobRunner;
import com.lunchcatch.ops.service.DailyBundleMetrics;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

/*
 * 트리거(스케줄, 이어받기 스캔)가 BatchJobRunner 에 올바르게 위임하는지만 본다.
 *
 * 묶음을 실제로 도는 로직(순서, 실패 전파, 재실행)과 재개 경로(resume)의 동작 자체는
 * BatchJobRunnerTest 가 본다. 계층 규칙(Service 는 Entry 를 부를 수 없다, 설계 문서 1.5절)
 * 때문에 실행 로직을 BatchJobRunner(Service)로 옮기면서 이 클래스는 얇아졌다(#362).
 */
@ExtendWith(MockitoExtension.class)
class DailyJobSchedulerTest {

    private static final LocalDate DATE = LocalDate.of(2026, 10, 6);
    private static final String FIRST = "LOAD_DAILY_CANDIDATE";

    @Mock
    private BatchExecutionService executions;

    @Mock
    private BatchJobRunner runner;

    @Mock
    private BatchJobRegistry registry;

    @Mock
    private DailyBundleMetrics bundleMetrics;

    @Mock
    private BatchExecutionMetrics executionMetrics;

    private DailyJobScheduler scheduler() {
        return new DailyJobScheduler(runner, registry, executions, bundleMetrics, executionMetrics);
    }

    private BatchExecutionLog row(String jobName, int attemptNo) {
        BatchExecutionLog row = BatchExecutionLog.running(jobName, DATE, "batch-2");
        ReflectionTestUtils.setField(row, "attemptNo", attemptNo);
        return row;
    }

    @Test
    @DisplayName("다른 서버가 묶음을 점유했으면 runner를 건드리지 않는다")
    void 점유에_실패하면_돌지_않는다() {
        when(executions.businessDate()).thenReturn(DATE);
        when(executions.claim(BatchJobRegistry.BUNDLE, DATE)).thenReturn(false);

        scheduler().runDailyBundle();

        verifyNoInteractions(runner);
    }

    @Test
    @DisplayName("묶음을 점유하면 runner에게 묶음을 돌리게 한다")
    void 점유하면_runner에게_맡긴다() {
        when(executions.businessDate()).thenReturn(DATE);
        when(executions.claim(BatchJobRegistry.BUNDLE, DATE)).thenReturn(true);

        scheduler().runDailyBundle();

        verify(runner).runBundle(DATE);
    }

    // 스케줄러 지표는 예외로만 실패를 안다. 정상으로 끝나면 실패한 묶음이 성공으로 남는다(#1505).
    @Test
    @DisplayName("묶음이 FAILED 로 닫혔으면 예외를 던진다")
    void 묶음이_실패하면_던진다() {
        when(executions.businessDate()).thenReturn(DATE);
        when(executions.claim(BatchJobRegistry.BUNDLE, DATE)).thenReturn(true);
        when(executions.isFailed(BatchJobRegistry.BUNDLE, DATE)).thenReturn(true);

        assertThatThrownBy(() -> scheduler().runDailyBundle())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("2026-10-06");
    }

    // 점유를 잃고 멈춘 것은 실패가 아니다. 행은 RUNNING 이고 판정은 이어받은 서버가 한다.
    @Test
    @DisplayName("묶음이 FAILED 가 아니면 예외 없이 끝난다")
    void 묶음이_실패가_아니면_던지지_않는다() {
        when(executions.businessDate()).thenReturn(DATE);
        when(executions.claim(BatchJobRegistry.BUNDLE, DATE)).thenReturn(true);
        when(executions.isFailed(BatchJobRegistry.BUNDLE, DATE)).thenReturn(false);

        assertThatCode(() -> scheduler().runDailyBundle()).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("생존 신호가 묶음과 묶음 밖 작업의 실패 지표도 새로 읽는다")
    void 생존_신호가_지표를_새로_읽는다() {
        scheduler().sendHeartbeat();

        verify(bundleMetrics).refresh();
        verify(executionMetrics).refresh();
    }

    @Test
    @DisplayName("묶음 상태를 읽지 못해도 생존 신호는 이미 보냈다")
    void 상태_읽기가_실패해도_신호는_보낸다() {
        doThrow(new IllegalStateException("DB 오류")).when(bundleMetrics).refresh();

        assertThatThrownBy(() -> scheduler().sendHeartbeat()).isInstanceOf(IllegalStateException.class);

        verify(executions).renewOwned();
    }

    @Test
    @DisplayName("묶음 밖 작업의 이력을 읽지 못해도 생존 신호는 이미 보냈다")
    void 이력_읽기가_실패해도_신호는_보낸다() {
        doThrow(new IllegalStateException("DB 오류")).when(executionMetrics).refresh();

        assertThatThrownBy(() -> scheduler().sendHeartbeat()).isInstanceOf(IllegalStateException.class);

        verify(executions).renewOwned();
    }

    @Test
    @DisplayName("생존 신호는 내가 들고 있는 행을 갱신한다")
    void 생존_신호() {
        scheduler().sendHeartbeat();

        verify(executions).renewOwned();
    }

    @Test
    @DisplayName("생존 신호가 돌다 만 행을 내놓는다")
    void 생존_신호가_돌다_만_행을_내놓는다() {
        scheduler().sendHeartbeat();

        verify(executions).releaseAbandoned();
    }

    // 먼저 내놓아야 같은 스캔에서 바로 집는다
    @Test
    @DisplayName("이어받기는 시작하지 못한 오늘 묶음을 먼저 내놓고 집는다")
    void 시작하지_못한_묶음을_먼저_내놓는다() {
        when(executions.businessDate()).thenReturn(DATE);

        scheduler().takeOverStale();

        InOrder order = inOrder(executions);
        order.verify(executions).requestNotStarted(BatchJobRegistry.BUNDLE, DATE);
        order.verify(executions).takeOverStale();
    }

    @Test
    @DisplayName("이어받은 행이 묶음의 단계면 따로 손대지 않는다")
    void 단계는_따로_손대지_않는다() {
        when(executions.takeOverStale()).thenReturn(List.of(row(FIRST, 1)));
        when(registry.classify(FIRST)).thenReturn(Kind.STEP);

        scheduler().takeOverStale();

        verify(runner, never()).resume(any(), any(), anyInt());
        verify(executions, never()).fail(any(), any(), any());
    }

    @Test
    @DisplayName("이어받은 행이 다시 실행할 수 있는 작업이면 세대와 함께 재개시킨다")
    void 재개할_수_있으면_resume을_부른다() {
        when(executions.takeOverStale()).thenReturn(List.of(row(BatchJobRegistry.BUNDLE, 2)));
        when(registry.classify(BatchJobRegistry.BUNDLE)).thenReturn(Kind.BUNDLE);

        scheduler().takeOverStale();

        verify(runner).resume(BatchJobRegistry.BUNDLE, DATE, 2);
    }

    @Test
    @DisplayName("다시 돌릴 경로가 없는 작업은 실패로 닫는다")
    void 재개_경로가_없으면_닫는다() {
        BatchExecutionLog orphan = row("EXPIRE_COUPON:42", 1);
        when(executions.takeOverStale()).thenReturn(List.of(orphan));
        when(registry.classify("EXPIRE_COUPON:42")).thenReturn(Kind.UNKNOWN);

        scheduler().takeOverStale();

        verify(executions).fail("EXPIRE_COUPON:42", DATE, "멈춘 실행을 이어받았으나 다시 돌릴 경로가 없다");
        verify(runner, never()).resume(any(), any(), anyInt());
    }

    @Test
    @DisplayName("이어받은 행 하나가 예외로 끝나도 나머지를 마저 돌고 끝에 던진다")
    void 한_행이_터져도_나머지를_돈다() {
        RuntimeException failure = new IllegalStateException("DB 오류");
        when(executions.takeOverStale()).thenReturn(List.of(row(BatchJobRegistry.BUNDLE, 2), row("STANDALONE", 3)));
        when(registry.classify(BatchJobRegistry.BUNDLE)).thenReturn(Kind.BUNDLE);
        when(registry.classify("STANDALONE")).thenReturn(Kind.STANDALONE);
        doThrow(failure).when(runner).resume(BatchJobRegistry.BUNDLE, DATE, 2);

        assertThatThrownBy(() -> scheduler().takeOverStale()).isSameAs(failure);

        verify(runner).resume("STANDALONE", DATE, 3);
    }

    @Test
    @DisplayName("이어받을 것이 없으면 아무것도 하지 않는다")
    void 이어받을_것이_없다() {
        when(executions.takeOverStale()).thenReturn(List.of());

        scheduler().takeOverStale();

        verifyNoInteractions(runner);
    }
}
