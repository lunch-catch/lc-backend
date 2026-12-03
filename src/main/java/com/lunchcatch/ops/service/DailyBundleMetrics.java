package com.lunchcatch.ops.service;

import com.lunchcatch.ops.scheduler.BatchJobRegistry;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.stereotype.Component;

/*
 * 오늘 00:00 묶음이 지금 실패한 채 있는지를 지표로 낸다(#1505).
 *
 * 묶음을 돈 서버가 실패를 세지 않고 실행 이력에서 읽는다. 세면 이어받거나 관리자가 다시 돌린 묶음의 실패가
 * 빠지고, 다른 서버가 다시 돌려 성공해도 0 으로 돌아오지 않는다.
 * 배치 서버마다 같은 행을 읽어 값이 같다. 그래서 경보는 서버의 값을 더하지 않고 최댓값을 본다.
 */
@Component
public class DailyBundleMetrics {

    static final String FAILED_METRIC = "batch_daily_bundle_failed";

    private final BatchExecutionService executions;

    // 레지스트리가 값을 약하게만 쥐므로 이 객체가 직접 들고 있는다
    private final AtomicInteger failed;

    public DailyBundleMetrics(BatchExecutionService executions, MeterRegistry meterRegistry) {
        this.executions = executions;
        this.failed = meterRegistry.gauge(FAILED_METRIC, new AtomicInteger());
    }

    // 오늘 묶음의 행이 FAILED 면 1, 아니면 0 으로 쓴다. 행을 읽지 못하면 예외를 올리고 앞의 값을 둔다
    public void refresh() {
        boolean bundleFailed = executions.isFailed(BatchJobRegistry.BUNDLE, executions.businessDate());
        failed.set(bundleFailed ? 1 : 0);
    }
}
