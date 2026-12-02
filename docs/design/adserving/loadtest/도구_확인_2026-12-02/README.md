# 부하 시험 도구 확인(2026-12-02)

측정 회차가 아니다. 결과 문서와 기준 초과 판정을 바꾼 것(#1463)이 lc-infra #300 을 적용한 부하 시험 환경에서 동작하는지 확인한 회차다. 측정 결과와 견주지 않는다.

| 항목 | 값 |
|---|---|
| 이미지 | develop `2d2e056` |
| API 서버 | 3대로 묶음, 트레이싱 켬 |
| 부하 | 초당 피드 100(노출 약 1,000), 데우기 4분, 램프업 1분, 유지 5분 |
| 유지 구간 | 2026-12-02 21:21:19 ~ 21:26:19 KST |
| 대상 그룹 | lc-infra #300 의 API 별 대상 그룹 6개(app, feed, swipes, impressions, wishlist, coupons) |

회차 폴더는 `alb-check-run1/` 이다. 아래 절은 그 회차 폴더를 새 코드로 다시 모아 그린 것이다. 기준 초과의 API 판정은 ALB 대상 그룹별 p99(피드 562.4ms, 노출 147.5ms)로 했다.

## 결과 문서에 그려진 절

`run` 이 회차마다 적는다(#1326). 유지 구간만 센다. 지연은 k6 가 본 성공한 요청의 p99 로, 오류는 k6 가 본 실패율로 판정한다(#1449). 분위수는 같은 uri 의 메서드를 합쳐 센다.
3회 묶음은 핵심 수치와 상세의 평균, 시간, 초당 값은 평균이고, 이름이 `_max`, `_inc`(건수)로 끝나거나 CPU 최대, 허용량 초과인 값은 가장 큰 값, 크레딧과 `_min` 은 가장 작은 값이다.

#### 핵심 수치(k6, 유지 구간)

통과 기준은 이 표로 판정한다. 성공 p50 / p95 / p99 는 성공한 요청(상태 200~399)만으로 낸 지연이고, 실패율에는 5xx 와 시간 초과, 앱에 닿기 전의 실패가 모두 든다. 실패 p99 는 판정에 쓰지 않는다.

| API(k6 꼬리표) | 회차 | 요청 | 초당 | 성공 p50 / p95 / p99 | 실패 | 실패율 | 실패 p99 |
|---|---|---|---|---|---|---|---|
| feed | alb-check-run1 | 29,982 | 99.9 | 49.9ms / 302.8ms / 556.2ms | 0 | 0.00% | 0.0ms |
| impression | alb-check-run1 | 299,820 | 999.4 | 105.7ms / 121.5ms / 146.9ms | 0 | 0.00% | 0.0ms |

#### 응답 상태 코드(k6, 유지 구간)

0 은 응답을 받지 못한 요청(시간 초과, 연결 실패)이다. 5xx 를 ALB 가 냈는지 API 서버가 냈는지는 k6 가 가를 수 없어 API 대시보드의 ALB 가 직접 낸 5xx 패널에서 본다.

| 요청 | 상태 | alb-check-run1 |
|---|---|---|
| GET /v1/feed | 200 | 30,068 |
| POST /v1/impressions | 202 | 299,863 |

#### 데우기 확인(유지 구간의 첫 1분과 나머지, k6 성공 요청 p99)

데우기가 모자라면 첫 1분이 나머지보다 크다. 판정에는 쓰지 않는다(#1457).

| API | 회차 | 첫 1분 | 나머지 | 첫 1분 ÷ 나머지 |
|---|---|---|---|---|
| feed | alb-check-run1 | 530.0ms | 574.0ms | 0.92 |
| impression | alb-check-run1 | 141.0ms | 150.0ms | 0.94 |

#### 상세

| 뜻 | 지표 | alb-check-run1 |
|---|---|---|
| - | `hikari_pending_max` | 10 |
| - | `hikari_active_max` | 19 |
| - | `hikari_timeout_inc` | 0 |
| - | `hikari_acquire_avg_ms` | 4.825 |
| - | `hikari_usage_avg_ms` | 76.351 |
| - | `mysql_commit_per_s` | 97.234 |
| - | `mysql_insert_per_s` | 22.19 |
| - | `mysql_threads_running_max` | 27 |
| - | `app_cpu_avg` | 0.523 |
| - | `app_cpu_max` | 0.906 |
| - | `loadgen_cpu_max_pct` | 14.844 |
| - | `http_5xx_inc` | - |
| - | `served_cards_inc` | 455,817.605 |
| - | `serve_log_failed_inc` | 0 |
| - | `serve_log_dropped_inc` | 31,052.747 |
| - | `impression_dispatch_backlog_max` | 206,444 |
| - | `impression_queue_max` | 30,000 |
| - | `impression_dropped_inc` | 200,274.048 |
| - | `impression_write_failed_inc` | 23.465 |
| - | `impression_write_lost_inc` | 0 |
| - | `relay_deduct_avg_s` | 1.505 |
| - | `relay_deduct_rows_per_s` | 159.544 |
| - | `rds_CPUUtilization` | 43.661 |
| - | `rds_CPUCreditBalance` | 6.753 |
| - | `valkey_lunchcatch-lt-cache-001_CPUCreditBalance` | 16.548 |
| - | `valkey_lunchcatch-lt-cache-001_NetworkBandwidthInAllowanceExceeded` | 0 |
| - | `valkey_lunchcatch-lt-cache-001_NetworkBandwidthOutAllowanceExceeded` | 0 |
| - | `valkey_lunchcatch-lt-cache-002_EngineCPUUtilization` | 6.017 |
| - | `valkey_lunchcatch-lt-cache-002_CPUCreditBalance` | 20.197 |
| - | `valkey_lunchcatch-lt-cache-002_NetworkBandwidthInAllowanceExceeded` | 0 |
| - | `valkey_lunchcatch-lt-cache-002_NetworkBandwidthOutAllowanceExceeded` | 0 |

<details><summary><b>alb-check-run1</b>: 대시보드, 트레이스, 기준 초과</summary>

### 대시보드

![alb-check-run1 2. API](../alb-check-out/alb-check-run1/dashboards/2._서비스/2._API.png)
![alb-check-run1 1. 광고 서빙](../alb-check-out/alb-check-run1/dashboards/3._도메인/1._광고_서빙.png)
![alb-check-run1 가장 느린 트레이스 587de9d6c8e4fa41f7c5ce90cbe7c9e7](../alb-check-out/alb-check-run1/traces/04-background-ImpressionDispatchJob.dispatchPending/trace.png)

#### 나머지 대시보드

| 분류 | 대시보드 |
|---|---|
| 개요 | [시스템 개요](../alb-check-out/alb-check-run1/dashboards/1._개요/시스템_개요.png) |
| 서비스 | [SLI](../alb-check-out/alb-check-run1/dashboards/2._서비스/1._SLI.png), [백그라운드 작업](../alb-check-out/alb-check-run1/dashboards/2._서비스/3._백그라운드_작업.png) |
| 런타임 | [애플리케이션 서버 자원](../alb-check-out/alb-check-run1/dashboards/4._런타임/애플리케이션_서버_자원.png) |
| 의존 시스템 | [RDB](../alb-check-out/alb-check-run1/dashboards/5._의존_시스템/1._RDB.png), [인메모리 DB](../alb-check-out/alb-check-run1/dashboards/5._의존_시스템/2._인메모리_DB.png), [외부 연동](../alb-check-out/alb-check-run1/dashboards/5._의존_시스템/3._외부_연동.png) |
| 인프라 | [호스트](../alb-check-out/alb-check-run1/dashboards/6._인프라/1._호스트.png), [모니터링 상태](../alb-check-out/alb-check-run1/dashboards/6._인프라/2._모니터링_상태.png) |
| 테스트 | [부하 시험](../alb-check-out/alb-check-run1/dashboards/7._테스트/부하_시험.png) |

### 트레이스

#### 기준을 넘은 그래프: API마다 응답 시간 p99

판정 값은 회차 구간의 최댓값이다.

| 대상 | 판정 값 | 걸린 시간 | 트레이스 ID | 트레이스 그림 | 로그 그림 | 로그 원문 | 경고와 오류 |
|---|---|---|---|---|---|---|---|
| `/v1/feed, 0.3` | 1.03초 | 2.07초 | `15c863b91f51d35b0384c5bc52f41b99` | [보기](../alb-check-out/alb-check-run1/traces/01-api-v1-feed-0.3/trace.png) | [보기](../alb-check-out/alb-check-run1/traces/01-api-v1-feed-0.3/logs.png) | [보기](../alb-check-out/alb-check-run1/traces/01-api-v1-feed-0.3/logs.txt) | - |
| `/v1/feed, 0.3` | 1.03초 | 1.31초 | `f2e3bbad25c0e2def7bf841d00f61ca7` | [보기](../alb-check-out/alb-check-run1/traces/02-api-v1-feed-0.3/trace.png) | [보기](../alb-check-out/alb-check-run1/traces/02-api-v1-feed-0.3/logs.png) | [보기](../alb-check-out/alb-check-run1/traces/02-api-v1-feed-0.3/logs.txt) | - |
| `/v1/feed, 0.3` | 1.03초 | 1.22초 | `d37049ee4499380cfad6db2000a18972` | [보기](../alb-check-out/alb-check-run1/traces/03-api-v1-feed-0.3/trace.png) | [보기](../alb-check-out/alb-check-run1/traces/03-api-v1-feed-0.3/logs.png) | [보기](../alb-check-out/alb-check-run1/traces/03-api-v1-feed-0.3/logs.txt) | - |

#### 기준을 넘은 백그라운드 작업

판정 값은 회차 구간의 최댓값이다.

| 종류 | 대상 | 판정 값 | 걸린 시간 | 트레이스 ID | 트레이스 그림 | 로그 그림 | 로그 원문 | 경고와 오류 |
|---|---|---|---|---|---|---|---|---|
| 아웃박스 릴레이 | `ImpressionDispatchJob.dispatchPending` | 6분 6초 | 1분 12초 | `587de9d6c8e4fa41f7c5ce90cbe7c9e7` | [보기](../alb-check-out/alb-check-run1/traces/04-background-ImpressionDispatchJob.dispatchPending/trace.png) | [보기](../alb-check-out/alb-check-run1/traces/04-background-ImpressionDispatchJob.dispatchPending/logs.png) | [보기](../alb-check-out/alb-check-run1/traces/04-background-ImpressionDispatchJob.dispatchPending/logs.txt) | - |
| 아웃박스 릴레이 | `ImpressionDispatchJob.dispatchPending` | 6분 6초 | 1.17초 | `9a0aa9dfc0cb8ee8f75569e2d536c356` | [보기](../alb-check-out/alb-check-run1/traces/05-background-ImpressionDispatchJob.dispatchPending/trace.png) | [보기](../alb-check-out/alb-check-run1/traces/05-background-ImpressionDispatchJob.dispatchPending/logs.png) | [보기](../alb-check-out/alb-check-run1/traces/05-background-ImpressionDispatchJob.dispatchPending/logs.txt) | - |
| 아웃박스 릴레이 | `ImpressionDispatchJob.dispatchPending` | 6분 6초 | 1.07초 | `4e1bd2e78b53c493f571ab13b59ef349` | [보기](../alb-check-out/alb-check-run1/traces/06-background-ImpressionDispatchJob.dispatchPending/trace.png) | [보기](../alb-check-out/alb-check-run1/traces/06-background-ImpressionDispatchJob.dispatchPending/logs.png) | [보기](../alb-check-out/alb-check-run1/traces/06-background-ImpressionDispatchJob.dispatchPending/logs.txt) | - |
| 비동기 워커 | `impression-writer` | 2분 30초 | 6.49초 | `bd71ce8b47d12597077db9ed750c3153` | [보기](../alb-check-out/alb-check-run1/traces/07-background-impression-writer/trace.png) | [보기](../alb-check-out/alb-check-run1/traces/07-background-impression-writer/logs.png) | [보기](../alb-check-out/alb-check-run1/traces/07-background-impression-writer/logs.txt) | - |
| 비동기 워커 | `impression-writer` | 2분 30초 | 5.24초 | `7ab7cac43d90bbaff6e375657a5a2f69` | [보기](../alb-check-out/alb-check-run1/traces/08-background-impression-writer/trace.png) | [보기](../alb-check-out/alb-check-run1/traces/08-background-impression-writer/logs.png) | [보기](../alb-check-out/alb-check-run1/traces/08-background-impression-writer/logs.txt) | - |
| 비동기 워커 | `impression-writer` | 2분 30초 | 5.14초 | `03f7e22290131c2efc0c69d6aceba551` | [보기](../alb-check-out/alb-check-run1/traces/09-background-impression-writer/trace.png) | [보기](../alb-check-out/alb-check-run1/traces/09-background-impression-writer/logs.png) | [보기](../alb-check-out/alb-check-run1/traces/09-background-impression-writer/logs.txt) | - |
| 비동기 워커 | `serve-log-writer` | 3분 1초 | 873.6ms | `1c721d8911c297720175382666e94728` | [보기](../alb-check-out/alb-check-run1/traces/10-background-serve-log-writer/trace.png) | [보기](../alb-check-out/alb-check-run1/traces/10-background-serve-log-writer/logs.png) | [보기](../alb-check-out/alb-check-run1/traces/10-background-serve-log-writer/logs.txt) | - |
| 비동기 워커 | `serve-log-writer` | 3분 1초 | 668.9ms | `71503106d8844404031d341a3c17cfba` | [보기](../alb-check-out/alb-check-run1/traces/11-background-serve-log-writer/trace.png) | [보기](../alb-check-out/alb-check-run1/traces/11-background-serve-log-writer/logs.png) | [보기](../alb-check-out/alb-check-run1/traces/11-background-serve-log-writer/logs.txt) | - |
| 비동기 워커 | `serve-log-writer` | 3분 1초 | 600.5ms | `12b218270e02f4ea05fb5cbb37493486` | [보기](../alb-check-out/alb-check-run1/traces/12-background-serve-log-writer/trace.png) | [보기](../alb-check-out/alb-check-run1/traces/12-background-serve-log-writer/logs.png) | [보기](../alb-check-out/alb-check-run1/traces/12-background-serve-log-writer/logs.txt) | - |

### 기준 초과(유지 구간)

#### API

p99 는 k6 가 본 유지 구간의 성공한 요청 p99 다(위 핵심 수치와 같은 값). k6 가 부르지 않은 API 는 값이 없어 판정하지 않는다.

| API | 기준 | p99 | 판정 | 가장 오래 걸린 트레이스 |
|---|---|---|---|---|
| GET /v1/feed | 300.0ms(설정) | 556.2ms | **넘음** | `f2e3bbad25c0e2def7bf841d00f61ca7` 1.31초 |
| POST /v1/impressions | 500.0ms(설정) | 146.9ms | 안 넘음 | - |

#### 요청 경로의 메서드

메서드는 그 API 아래에서 그 API 의 기준을 넘은 자식 스팬이다. 남은 트레이스(앞단 샘플링과 테일 샘플링을 지난 것)만 세어 넘은 수는 전체 요청의 수가 아니다. 우리 코드의 메서드에는 스팬이 없어 DB 쿼리, 외부 호출 같은 경계만 나온다

| API | 메서드 | 기준 | 넘은 수 | p99 | 가장 오래 걸린 트레이스 |
|---|---|---|---|---|---|
| GET /v1/feed | `Session.find com.lunchcatch.member.entity.Member` | 300.0ms | 30 | 989.6ms | `42ac284d26ab61f5fda6ae1b2b094675` |
| GET /v1/feed | `MemberRepository.findById` | 300.0ms | 30 | 989.6ms | `42ac284d26ab61f5fda6ae1b2b094675` |
| GET /v1/feed | `SELECT lunchcatch.member_profile` | 300.0ms | 11 | 590.7ms | `42ac284d26ab61f5fda6ae1b2b094675` |
| GET /v1/feed | `SELECT lunchcatch.member` | 300.0ms | 7 | 615.0ms | `77b68dd815641bb1099470bba785eb27` |

#### 릴레이와 워커

| 작업 | 종류 | 기준 | 값 | 판정 | 참고 |
|---|---|---|---|---|---|
| `adserving.impression` | 아웃박스 릴레이 | 5.00초(기본값) | 발행 지연 p99 6분 4초 | **넘음** | 미발행 최대 106972, 가장 오래 기다린 미발행 394.0초 |
| `adserving.impression-write` | 비동기 워커 | 5.00초(기본값) | 가장 오래 기다린 일 2분 30초 | **넘음** | 대기열 최대 30000 |
| `adserving.serve-log-write` | 비동기 워커 | 5.00초(기본값) | 가장 오래 기다린 일 3분 1초 | **넘음** | 대기열 최대 15000 |
| `coupon.issue` | 비동기 워커 | 1.00초(설정) | 가장 오래 기다린 일 0.0ms | 안 넘음 | 대기열 최대 0 |
| `coupon.issue-recovery` | 비동기 워커 | 1.00초(설정) | 가장 오래 기다린 일 0.0ms | 안 넘음 | 대기열 최대 0 |
| `coupon.sold-out-notification` | 비동기 워커 | 6.00초(설정) | 가장 오래 기다린 일 0.0ms | 안 넘음 | 대기열 최대 0 |

#### 기준을 넘은 cron

| 작업 | 기준 | 구간에 실행 | 실행 한 번 | 판정 |
|---|---|---|---|---|
| `CandidateBudgetRefreshJob.refresh()` | 10분(기본값) | 있음 | 1분 17초 | 안 넘음 |
| `CouponExpirationJob.expireCoupons()` | 5분(설정) | 있음 | 1.64초 | 안 넘음 |
| `DailyJobScheduler.sendHeartbeat()` | 판정하지 않음(상태 확인) | 있음 | 948.0ms | - |
| `DailyJobScheduler.takeOverStale()` | 판정하지 않음(상태 확인) | 있음 | 705.4ms | - |
| `CouponConsistencyJob.verifyCoupons()` | 10분(기본값) | 없음 | - | - |
| `CouponIssueCloseJob.closeCoupons()` | 10분(기본값) | 없음 | - | - |
| `CouponIssueOpenJob.openCoupons()` | 10분(기본값) | 없음 | - | - |
| `CouponPreparationJob.prepareCoupons()` | 7시간 55분(설정) | 없음 | - | - |
| `CouponQueuePreparationJob.prepareQueues()` | 5분(설정) | 없음 | - | - |
| `DailyAggregationJob.run()` | 10분(기본값) | 없음 | - | - |
| `DailyJobScheduler.runDailyBundle()` | 10분(기본값) | 없음 | - | - |
| `EventLogRetentionJob.purgeExpiredEvents()` | 10분(기본값) | 없음 | - | - |
| `KakaoUnlinkRetryScheduler.retryPendingUnlinks()` | 10분(기본값) | 없음 | - | - |
| `LogRetentionJob.purgeExpired()` | 10분(기본값) | 없음 | - | - |
| `PgChargeReconciliationScheduler.reconcile()` | 10분(기본값) | 없음 | - | - |
| `TemplateVersionPurgeScheduler.purgeSoftDeletedVersions()` | 10분(기본값) | 없음 | - | - |

</details>
<!-- /result:alb-check-out -->

