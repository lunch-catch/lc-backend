package com.lunchcatch.analytics.event.service;

import com.lunchcatch.analytics.config.FunnelEventBatchProperties;
import com.lunchcatch.analytics.event.EventRecord;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongSupplier;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/*
 * 퍼널 이벤트를 대기열에 모았다가 전용 스레드가 묶어서 event_log 에 쓴다. 호출한 쪽은 기록을 기다리지 않는다.
 *
 * 퍼널 기록은 원천 업무의 판정과 과금에 쓰지 않는다. 그래서 유실을 허용하고, 대신 분석의 어떤 실패도
 * 원천 업무로 번지지 않게 한다. 대기열이 가득 차면 새 이벤트를 버리고, 기록이 실패하면 예외를 던지지 않고
 * 경고 로그와 지표로만 남긴다. 돈과 맞아야 하는 건수는 원천 도메인의 집계 조회로 다시 센다.
 *
 * 이벤트 한 건마다 커밋하던 것을 묶음마다 한 번으로 줄였다(#1429). 노출 유입 중 DB 가 실행한 쿼리의
 * 20% 가 event_log INSERT 였고, 로컬 실험에서 그 비용의 대부분이 커밋이었다.
 *
 * 실행기를 스프링 빈으로 노출하지 않는다. Executor 빈이 하나라도 있으면 부트가 기본 작업 실행기를
 * 만들지 않는다. 그래서 @Async 대신 이 서비스가 스레드를 직접 든다.
 *
 * 대기열 크기와 스레드 수는 근거 없이 정한 예시값이다. 측정한 뒤 확정한다.
 */
@Slf4j
@Service
public class FunnelEventRecorder {

    static final String METRIC = "analytics_funnel_event_total";
    static final int QUEUE_CAPACITY = 20_000;
    private static final int THREADS = 2;

    private final EventLogWriter writer;
    private final MeterRegistry registry;
    private final BlockingQueue<EventRecord> queue = new ArrayBlockingQueue<>(QUEUE_CAPACITY);
    private final int batchSize;
    private final long flushNanos;
    private final Timing timing;
    private final Sleeper sleeper;
    private final LongSupplier nanoTime;
    private final List<Thread> workers = new ArrayList<>();
    private volatile boolean accepting = true;

    @Autowired
    public FunnelEventRecorder(EventLogWriter writer, MeterRegistry registry, FunnelEventBatchProperties properties) {
        this(writer, registry, properties.batchSize(), properties.flushInterval(), Timing.DEFAULT,
                Thread::sleep, System::nanoTime, true);
    }

    // 테스트가 시계와 쉬는 방법을 바꾸거나, 스레드를 띄우지 않고 processNext 로 한 묶음씩 돌리려고 쓴다
    FunnelEventRecorder(EventLogWriter writer, MeterRegistry registry, int batchSize, Duration flushInterval,
                        Timing timing, Sleeper sleeper, LongSupplier nanoTime, boolean start) {
        this.writer = writer;
        this.registry = registry;
        this.batchSize = batchSize;
        this.flushNanos = flushInterval.toNanos();
        this.timing = timing;
        this.sleeper = sleeper;
        this.nanoTime = nanoTime;
        registerCounters();
        if (start) {
            ThreadFactory threads = daemonThreads();
            for (int i = 0; i < THREADS; i++) {
                Thread worker = threads.newThread(this::runWorker);
                workers.add(worker);
                worker.start();
            }
        }
    }

    // 첫 사건 전에도 시리즈가 있어야 increase() 가 첫 증가를 센다
    private void registerCounters() {
        for (String result : List.of("recorded", "duplicate", "rejected", "failed")) {
            registry.counter(METRIC, "result", result);
        }
    }

    /*
     * 받는지 확인한 뒤 넣기 전에 종료가 대기열을 비우고 끝났으면 그 이벤트를 아무도 꺼내지 않는다.
     * 넣은 뒤 다시 확인해 아직 대기열에 남아 있으면 빼고 rejected 로 센다.
     */
    public void record(EventRecord record) {
        if (!accepting || !queue.offer(record) || (!accepting && queue.remove(record))) {
            count("rejected", 1);
        }
    }

    private void runWorker() {
        try {
            boolean running = true;
            while (running) {
                running = processNext();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /*
     * 묶음 하나를 모아 쓴다. 첫 이벤트를 기다린 뒤 묶음 크기가 차거나 묶음 주기가 지날 때까지 더 모은다.
     * 종료 중이면 기다리지 않고 남은 것을 꺼낸다. 종료 중이고 대기열이 비었으면 false 를 돌려준다.
     */
    boolean processNext() throws InterruptedException {
        EventRecord first = queue.poll(flushNanos, TimeUnit.NANOSECONDS);
        if (first == null) {
            return accepting;
        }
        List<EventRecord> batch = new ArrayList<>(batchSize);
        batch.add(first);
        long deadline = nanoTime.getAsLong() + flushNanos;
        try {
            while (batch.size() < batchSize) {
                queue.drainTo(batch, batchSize - batch.size());
                long left = deadline - nanoTime.getAsLong();
                if (batch.size() >= batchSize || !accepting || left <= 0) {
                    break;
                }
                EventRecord next = queue.poll(left, TimeUnit.NANOSECONDS);
                if (next == null) {
                    break;
                }
                batch.add(next);
            }
        } catch (InterruptedException e) {
            // 종료가 상한을 넘겨 모으는 중에 멈추면 꺼내 둔 묶음은 대기열에 없어 종료가 세지 못한다
            drop(batch.size(), 0, e.getClass().getSimpleName());
            throw e;
        }
        write(batch);
        return true;
    }

    /*
     * 실패하면 정해 둔 만큼 쉬고 다시 쓴다. 다 쓰거나 첫 시도부터의 상한을 넘으면 묶음을 버린다.
     * 시도 하나가 쿼리 시간 제한까지 걸릴 수 있어 횟수만으로는 상한을 지키지 못한다.
     */
    private void write(List<EventRecord> batch) throws InterruptedException {
        long start = nanoTime.getAsLong();
        for (int attempt = 0; ; attempt++) {
            try {
                // 다시 쓸 때는 앞 시도가 실제로 넣은 행을 빼고 쓴다(#1467)
                EventLogWriter.BatchResult result = attempt == 0 ? writer.writeBatch(batch) : writer.rewriteBatch(batch);
                count("recorded", result.inserted());
                count("duplicate", result.duplicated());
                count("failed", result.invalid());
                return;
            } catch (RuntimeException e) {
                boolean retriesLeft = attempt < timing.retryDelays().size();
                if (!retriesLeft || exceedsDeadline(start, timing.retryDelays().get(attempt))) {
                    drop(batch.size(), attempt + 1, e.getClass().getSimpleName());
                    return;
                }
                sleepBeforeRetry(batch.size(), attempt + 1, timing.retryDelays().get(attempt));
            }
        }
    }

    // 종료가 상한을 넘겨 스레드를 멈추면 쉬는 중에 깨어난다. 그 묶음은 버리고 센다
    private void sleepBeforeRetry(int size, int attempts, Duration delay) throws InterruptedException {
        try {
            sleeper.sleep(delay);
        } catch (InterruptedException e) {
            drop(size, attempts, e.getClass().getSimpleName());
            throw e;
        }
    }

    private boolean exceedsDeadline(long start, Duration delay) {
        return nanoTime.getAsLong() - start + delay.toNanos() > timing.retryDeadline().toNanos();
    }

    private void drop(int size, int attempts, String exceptionType) {
        count("failed", size);
        log.warn("event=ANALYTICS_FUNNEL_EVENT_RECORD_FAILED count={} attempts={} exceptionType={} fallback=DROP_EVENTS",
                size, attempts, exceptionType);
    }

    private void count(String result, int amount) {
        if (amount > 0) {
            registry.counter(METRIC, "result", result).increment(amount);
        }
    }

    /*
     * 새 이벤트를 받지 않고, 스레드가 대기열을 비우고 끝나기를 상한까지 기다린다. 배포마다 생기는 유실을 없앤다.
     * 상한 안에 끝나지 않으면 스레드를 멈추고 대기열에 남은 이벤트를 failed 로 센다.
     */
    @PreDestroy
    void shutdown() {
        accepting = false;
        long deadline = System.nanoTime() + timing.drainLimit().toNanos();
        try {
            for (Thread worker : workers) {
                long left = deadline - System.nanoTime();
                if (left > 0) {
                    worker.join(Duration.ofNanos(left));
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        workers.forEach(Thread::interrupt);
        List<EventRecord> left = new ArrayList<>();
        queue.drainTo(left);
        if (!left.isEmpty()) {
            count("failed", left.size());
            log.warn("event=ANALYTICS_FUNNEL_EVENT_RECORD_FAILED count={} reason=SHUTDOWN_DRAIN_TIMEOUT fallback=DROP_EVENTS",
                    left.size());
        }
    }

    /*
     * 데몬으로 만들지 않으면 이 스레드가 JVM 종료를 붙잡는다.
     * 패키지 범위로 두어 테스트가 그 성질을 직접 본다.
     */
    static ThreadFactory daemonThreads() {
        AtomicInteger sequence = new AtomicInteger();
        return task -> {
            Thread thread = new Thread(task, "funnel-event-" + sequence.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
    }

    // 다시 쓰기 전에 쉬는 시간과 첫 시도부터의 상한, 종료할 때 대기열을 비우며 기다리는 상한이다. 측정하지 않은 값이다
    record Timing(List<Duration> retryDelays, Duration retryDeadline, Duration drainLimit) {

        static final Timing DEFAULT = new Timing(List.of(Duration.ofSeconds(1), Duration.ofSeconds(2)),
                Duration.ofSeconds(10), Duration.ofSeconds(5));
    }

    @FunctionalInterface
    interface Sleeper {

        void sleep(Duration duration) throws InterruptedException;
    }
}
