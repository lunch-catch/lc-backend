# RDS Primary 페일오버 장애 주입 시험 결과

[장애 주입 시험](adserving_장애_주입_시험.md)의 F1 결과를 적는다. 조건과 판정 기준은 그 문서가 갖는다.

## 1. 요약

| 볼 것 | 결과 |
|---|---|
| 회차 | `fault-F1`. develop `939bf3e3`, API 서버 3대로 묶고 헬스체크 교체를 멈췄다. 초당 피드 50건이다. 유지 구간은 15:09:01 ~ 15:33:01(24분)이다. DB 는 `db.t4g.micro`(메모리 1GB), gp3 20GB, Multi-AZ 다 |
| 페일오버 | 15:12:01 에 `reboot-db-instance --force-failover` 를 요청했다. RDS 는 15분 동안 아무 이벤트도 남기지 않다가 15:27:45 에 복구를 시작했다. 15:31 과 15:33 에 같은 AZ 에서 두 번 재시작했고 15:33:41 에 페일오버를 끝냈다. 요청부터 21분 40초다 |
| 판정 | 회차 뒤 유효 노출 427,126건과 판정 427,126건이 같다. 밀린 것은 0건이다 |
| 노출 유실 | **기준(1% 미만)을 넘었다.** 202 를 받은 노출 588,826건 중 239,988건(40.8%)을 잃었다. 대기열이 차서 버린 것이 233,466건이다 |
| 요청 실패 | 피드 13,229건(18.4%)이 500 이었다. 15:27 무렵부터 유지 구간이 끝날 때까지 피드가 모두 실패했다 |
| 무부하 비교 | 부하 없이 같은 요청을 하니 RDS 이벤트로 6초 뒤 페일오버를 시작해 51초 만에 끝났다(4장) |

설계는 60 ~ 120초 페일오버를 전제로 했다. 이 환경에서는 부하 아래 페일오버가 20분 넘게 걸렸다. 그동안 노출 저장이 밀려 노출의 40% 를 잃었고, DB 가 재시작하는 5분 동안 피드가 실패했다. 판정 정합은 지켜졌다.

## 2. 시간 흐름

| 시각 | 일 | 근거 |
|---|---|---|
| 15:03:59 | 부하를 걸었다. 유지 구간은 15:09:01 부터다 | `fault.txt`, `구간.txt` |
| 15:08 ~ 15:12 | 부하가 상한에 닿자 릴레이의 밀린 노출이 늘기 시작했다. 페일오버를 요청하기 전이다 | 백그라운드 작업 대시보드의 "릴레이별 미발행 건수" |
| 15:12:01 | 페일오버를 요청했다. DB 상태가 `rebooting` 이 됐지만 주 DB 는 요청을 계속 받았다 | `fault.txt`, RDS 상태 |
| 15:12 ~ 15:27 | 릴레이의 넘김이 거의 0 으로 떨어지고 노출 저장 워커가 기다린 시간이 늘었다. 15:13 무렵부터 노출 저장 대기열이 가득 차 버리기 시작했다. 그동안 DB 의 EBS 대역폭 잔고가 50% 에서 10% 로 줄었다 | "릴레이별 발행 건수", "워커별 작업 대기 시간", "워커별 대기열 사용률", CloudWatch `EBSByteBalance%` |
| 15:27:45 | RDS 가 `Multi-AZ instance recovery started` 를 남겼다. 이 무렵부터 피드가 모두 500 을 냈다 | [`rds-events.txt`](captures/fault-F1/rds-events.txt), API 대시보드의 "엔드포인트별 5xx 비율" |
| 15:31:36 ~ 15:31:55 | `Multi-AZ instance activation started` 뒤 DB 가 재시작했다. 대기 DB 로 넘기지 않고 같은 AZ 에서 다시 올린 것이다 | `rds-events.txt` |
| 15:33:01 | RDS 가 메모리 부족으로 `innodb_buffer_pool_size` 를 28MB 로 낮췄다(RDS-EVENT-0403). 유지 구간이 끝났다 | `rds-events.txt`, `구간.txt` |
| 15:33:08 | DB 가 다시 재시작했다 | `rds-events.txt` |
| 15:33:41 | `Multi-AZ instance failover completed` | `rds-events.txt` |
| 15:40:17 | 노출과 판정을 맞대 봤다. 유효 427,126건, 판정 427,126건, 밀린 것 0건이다. 그 사이 밀린 노출은 최대 445,772건까지 쌓였다 | `fault.txt`, `run.out` |

![fault-F1 백그라운드 작업](captures/fault-F1/dashboards/2._서비스/3._백그라운드_작업.png)
![fault-F1 API](captures/fault-F1/dashboards/2._서비스/2._API.png)

| 분류 | 대시보드 |
|---|---|
| 개요 | [시스템 개요](captures/fault-F1/dashboards/1._개요/시스템_개요.png) |
| 서비스 | [SLI](captures/fault-F1/dashboards/2._서비스/1._SLI.png) |
| 도메인 | [광고 서빙](captures/fault-F1/dashboards/3._도메인/1._광고_서빙.png) |
| 런타임 | [애플리케이션 서버 자원](captures/fault-F1/dashboards/4._런타임/애플리케이션_서버_자원.png) |
| 의존 시스템 | [RDB](captures/fault-F1/dashboards/5._의존_시스템/1._RDB.png), [인메모리 DB](captures/fault-F1/dashboards/5._의존_시스템/2._인메모리_DB.png), [외부 연동](captures/fault-F1/dashboards/5._의존_시스템/3._외부_연동.png) |
| 인프라 | [호스트](captures/fault-F1/dashboards/6._인프라/1._호스트.png), [모니터링 상태](captures/fault-F1/dashboards/6._인프라/2._모니터링_상태.png) |
| 테스트 | [부하 시험](captures/fault-F1/dashboards/7._테스트/부하_시험.png) |

기준을 넘은 트레이스는 [`traces.txt`](captures/fault-F1/traces.txt)가 고른 목록이고 그림과 로그는 [`traces/`](captures/fault-F1/traces/)에 있다.

## 3. 판정

| 볼 것 | 기준 | 결과 | 판정 |
|---|---|---|---|
| 회복까지 걸린 시간 | 120초 이하 | 페일오버가 요청부터 21분 40초 걸렸다. 피드의 500 은 15:27 무렵부터 유지 구간이 끝날 때까지 이어졌다 | **실패** |
| 노출 유실 | 1% 미만 | 239,988건(40.8%) | **실패** |
| 판정이 빠진 유효 노출 | 릴레이가 밀린 노출을 다 넘긴 뒤 0건 | 유효 427,126건 = 판정 427,126건, 밀린 것 0건 | 통과 |
| 판정이 둘인 유효 노출 | 0건 | 판정 수가 유효 노출 수를 넘지 않았다 | 통과 |

## 4. 설계와 다른 점

**부하 아래 페일오버가 20분 넘게 걸렸다.** 설계는 60 ~ 120초를 전제로 서버 메모리의 회원 정보(최대 30초)와 노출 대기열(서버마다 10,000건)로 버틴다고 적었다.

- 요청 뒤 15분 동안 RDS 는 이벤트를 남기지 않았고 주 DB 는 계속 요청을 받았다. 그 뒤 대기 DB 로 넘기지 않고 같은 AZ 에서 두 번 재시작한 다음 페일오버를 끝냈다. 두 번째 재시작은 메모리 부족 때문이다.
- 부하 없이 같은 요청을 하면 빨리 끝난다(아래 무부하 비교). 그래서 지연은 부하 때문이다. 15분 동안 RDS 가 무엇을 기다렸는지는 이벤트와 [공식 문서](https://docs.aws.amazon.com/AmazonRDS/latest/UserGuide/Concepts.MultiAZ.Failover.html)로 가르지 못했다. 문서는 큰 트랜잭션과 긴 복구가 페일오버를 늘린다고만 적었다. 이 회차는 오류 로그를 남기지 않았다. 다음 F1 은 `fault.sh` 가 오류 로그를 CloudWatch Logs 로 내보내 남긴다.

**노출 저장이 페일오버 전부터 밀렸다.** 설계는 DB 가 멈춘 동안만 대기열에 쌓는다고 적었다.

- 노출 저장 대기열은 DB 가 멈추기 훨씬 전인 15:13 무렵부터 가득 찼다. 릴레이의 밀린 노출은 요청 전인 15:08 부터 늘었다.
- 상한 부하에서 DB 가 노출 쓰기를 따라가지 못한 것이다. 그 위에 페일오버를 기다리는 동안 DB 가 더 느려진 것으로 보이지만, 무엇이 얼마나 느리게 했는지는 가르지 못했다. 그동안 EBS 대역폭 잔고는 50% 에서 10% 로 줄었다.
- 버린 233,466건은 대부분 DB 가 아직 응답하던 15:13 ~ 15:27 에 나왔다.

**DB 가 재시작하는 동안 피드가 실패했다.** 설계는 서버 메모리의 회원에게는 피드가 나간다고 적었다. 15:27 무렵부터 피드가 모두 500 이었다. 회원 정보를 메모리에 둔 30초를 넘긴 장애라 설계의 범위 밖이다.

### 무부하 비교

부하가 원인인지 가르려고 새 환경에서 부하 없이 같은 요청을 한 번 했다. 캡처는 [`captures/fault-F1-무부하/`](captures/fault-F1-무부하/)에 있다.

| | 요청 → 시작 | 요청 → 끝 |
|---|---|---|
| 부하 없음(16:15:12 요청) | 6초 | 51초 |
| 부하 아래(15:12:01 요청) | 15분 44초 뒤 복구를 시작했고 failover started 는 남지 않았다 | 21분 40초 |

- 부하 없는 회차의 RDS 이벤트는 failover started(16:15:18), 재시작 두 번, failover completed(16:16:03)뿐이다. 부하 아래에서 난 복구(recovery), 같은 AZ 의 activation, 메모리 부족은 없었다([`rds-events.txt`](captures/fault-F1-무부하/rds-events.txt)).
- 오류 로그에서 새 주 DB 의 MySQL 은 16:15:31 에 시작해 16:15:34 에 연결을 받았다. 크래시 복구(XA)는 7ms 에 끝났다([`rds-error.log`](captures/fault-F1-무부하/rds-error.log)). 멈춘 주 DB 의 종료 기록은 로그에 남지 않았다.
- 같은 로그에 `performance_schema=OFF` 가 있다. 이 DB 는 `performance_schema` 를 켜지 않았다.
- 부하 아래의 오류 로그와 견줘야 15분 동안 무엇을 기다렸는지 가를 수 있다. 다음 F1 회차가 같은 파일을 남긴다.

### 1차 회차(회차 조건이 설계와 달랐다)

같은 날 11:16 에 돈 1차 회차는 결과로 쓰지 않는다. 캡처는 [`captures/fault-F1-1차/`](captures/fault-F1-1차/)에 있다.

- 유지 구간이 10분이었다. 11:24:14 에 요청한 페일오버를 RDS 가 11:36:16 에 시작했고 11:36:56 에 끝냈다. 부하는 그 전에 끝나 페일오버가 부하 밖에서 일어났다. 유지를 24분으로 늘려 고쳤다. 24분은 부하 생성기에 보내는 원격 명령의 상한(30분)에 드는 가장 긴 값이다.
- 그래도 그 회차에서 노출 299,770건 중 71,667건(23.9%)을 잃었다. 요청 뒤 11:26 무렵부터 노출 저장 대기열이 가득 찼다. DB 가 멈추지 않았는데 노출 저장이 밀린 것은 재시험과 같은 모양이다. 피드와 노출의 실패는 없었고 판정이 빠진 유효 노출도 0건이다(유효 303,980 = 판정 303,980).

## 5. 경고 로그

`run` 이 회차 구간의 `ADSERVING_` 경고와 오류를 이벤트별로 세어 이 절의 표에 적는다(#1094).

| 회차 | 수준 | 이벤트 | 건수 |
|---|---|---|---|
| fault-F1 | ERROR | ADSERVING_IMPRESSION_WRITE_FAILED | 282 |
| fault-F1 | ERROR | ADSERVING_FEED_SERVE_LOG_WRITE_FAILED | 136 |
| fault-F1 | ERROR | ADSERVING_FEED_VISIT_WRITE_FAILED | 127 |
| fault-F1 | WARN | ADSERVING_CANDIDATE_CACHE_RELOAD_FAILED | 1 |
| fault-F1 | WARN | ADSERVING_IMPRESSION_BACKLOG_COUNT_FAILED | 1 |
| fault-F1 | WARN | ADSERVING_IMPRESSION_DISPATCH_FAILED | 1 |
| fault-F1 | 수집 | APP_SCRAPE_MISSED | 0 |
| fault-F1 | 수집 | BATCH_SCRAPE_MISSED | 0 |
