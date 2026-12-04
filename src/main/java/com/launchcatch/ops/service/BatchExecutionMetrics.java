package com.launchcatch.ops.service;

import com.launchcatch.ops.scheduler.BatchJobRegistry;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/*
 * 묶음 밖 작업마다 가장 최근 실행이 실패로 남아 있는지를 지표로 낸다(#1530).
 *
 * 스케줄러 지표는 @Scheduled 메서드가 예외로 끝나야 실패를 안다. 이어받거나 관리자가 다시 돌린 작업은 스케줄러를
 * 거치지 않고, 쿠폰 배치는 예외를 잡아 실행 이력에만 남긴다. 실행 이력에는 어느 길로 돌았든 결과가 남는다.
 *
 * 00:00 묶음과 그 단계는 DailyBundleMetrics 가 맡는다. 여기서도 내면 실패 하나에 경보가 겹쳐 울린다.
 * 배치 서버마다 같은 행을 읽어 값이 같다. 그래서 서버의 값을 더하지 않고 최댓값을 본다.
 */
@Component
public class BatchExecutionMetrics {

    static final String FAILED_METRIC = "batch_execution_failed";

    private final BatchExecutionService executions;

    // 레지스트리가 값을 약하게만 쥐므로 이 객체가 직접 들고 있는다
    private final Map<String, AtomicInteger> failedByJob;

    public BatchExecutionMetrics(BatchExecutionService executions, BatchJobRegistry jobs, MeterRegistry meterRegistry) {
        this.executions = executions;
        // 꼬리표를 job 으로 두면 Prometheus 가 서비스에 붙이는 job 라벨과 겹친다
        this.failedByJob = jobs.standaloneJobNames().stream().collect(Collectors.toUnmodifiableMap(
                Function.identity(),
                jobName -> meterRegistry.gauge(FAILED_METRIC, Tags.of("job_name", jobName), new AtomicInteger())));
    }

    // 이력을 읽지 못하면 예외를 올리고 앞의 값을 둔다.
    public void refresh() {
        Set<String> failed = executions.findLatestFailed(failedByJob.keySet());
        failedByJob.forEach((jobName, value) -> value.set(failed.contains(jobName) ? 1 : 0));
    }
}
