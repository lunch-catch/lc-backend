package com.launchcatch.ops.service;

import com.launchcatch.ops.scheduler.BatchJobRegistry;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.stereotype.Component;

/*
 * 오늘 00:00 묶음이 실패했거나 마감까지 끝나지 못한 채 있는지를 지표로 낸다(#1505).
 *
 * FAILED 만 보면 실패를 기록하지 못한 묶음을 놓친다. 단계가 실패하는 순간 DB 가 끊기면 행이 RUNNING 으로 남고,
 * 00:00 에 끊기면 행이 아예 없다. 그래서 마감이 지나면 성공하지 못한 묶음을 모두 실패로 본다.
 *
 * 묶음을 돈 서버가 실패를 세지 않고 실행 이력에서 읽는다. 세면 이어받거나 관리자가 다시 돌린 묶음의 실패가
 * 빠지고, 다른 서버가 다시 돌려 성공해도 0 으로 돌아오지 않는다.
 * 배치 서버마다 같은 행을 읽어 값이 같다. 그래서 경보는 서버의 값을 더하지 않고 최댓값을 본다.
 */
@Component
public class DailyBundleMetrics {

    static final String FAILED_METRIC = "batch_daily_bundle_failed";

    // 묶음이 끝나야 하는 시각을 00:00 에서 잰 시간이다. 원본은 배치 운영 문서 2장의 "00:00 묶음의 마감" 이다
    private static final Duration DEADLINE = Duration.ofMinutes(10);

    private final BatchExecutionService executions;
    private final Clock clock;

    // 레지스트리가 값을 약하게만 쥐므로 이 객체가 직접 들고 있는다
    private final AtomicInteger failed;

    public DailyBundleMetrics(BatchExecutionService executions, Clock clock, MeterRegistry meterRegistry) {
        this.executions = executions;
        this.clock = clock;
        this.failed = meterRegistry.gauge(FAILED_METRIC, new AtomicInteger());
    }

    /*
     * 마감 전에는 오늘 묶음이 FAILED 일 때만, 마감부터는 성공하지 못했으면 1 로 쓴다. 그 밖에는 0 이다.
     * 행을 읽지 못하면 예외를 올리고 앞의 값을 둔다.
     */
    public void refresh() {
        LocalDate today = executions.businessDate();
        boolean deadlinePassed = !LocalDateTime.now(clock).isBefore(today.atStartOfDay().plus(DEADLINE));
        boolean bundleFailed = deadlinePassed
                ? executions.isUnfinished(BatchJobRegistry.BUNDLE, today)
                : executions.isFailed(BatchJobRegistry.BUNDLE, today);
        failed.set(bundleFailed ? 1 : 0);
    }
}
