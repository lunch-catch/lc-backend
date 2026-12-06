# RDS Primary 페일오버 장애 주입 시험 결과

[장애 주입 시험](adserving_장애_주입_시험.md)의 F1 결과를 적는다. 조건과 판정 기준은 그 문서가 갖는다.

## 1. 요약

| 볼 것 | 결과 |
|---|---|
| 회차 | `fault-F1`. `run.out` 의 `scenario` 줄이 `939bf3e` 라 시험할 커밋과 같다([`run.out`](captures/fault-F1/run.out)). API 서버 3대로 묶었고 오토스케일링 활동은 없었다([`scaling.txt`](captures/fault-F1/scaling.txt)). 초당 피드 50건이다. 유지 구간은 15:09:01 ~ 15:33:01(24분)이다([`run.out`](captures/fault-F1/run.out) 의 `hold`) |
| 페일오버 | 15:12:01 에 페일오버를 요청했다([`fault.txt`](captures/fault-F1/fault.txt)). RDS 는 15:27:45 에 첫 이벤트(`Multi-AZ instance recovery started`)를 남겼고 15:33:41 에 `Multi-AZ instance failover completed` 를 남겼다. 요청부터 21분 40초다. `failover started` 이벤트는 남지 않았다([`rds-events.txt`](captures/fault-F1/rds-events.txt)) |
| 회복 | 서버가 잰 피드 5xx 비율은 15:28 무렵 오르고 15:33 무렵 0 으로 돌아왔다. 요청부터 약 21분이다([API](captures/fault-F1/dashboards/2._서비스/2._API.png)의 "엔드포인트별 5xx 비율") |
| 판정 | 회차 뒤 유효 노출 427,126건과 판정 427,126건이 같다. 밀린 것은 0건이다([`fault.txt`](captures/fault-F1/fault.txt)) |
| 노출 유실 | **기준(1% 미만)을 넘었다.** 202 를 받은 노출 588,826건 중 239,988건(40.8%)을 잃었다. 대기열이 차서 버린 것이 233,466건, DB 에 끝내 못 쓴 것이 6,521건이다([`loss.txt`](captures/fault-F1/loss.txt), [`run.out`](captures/fault-F1/run.out)) |
| 서빙 로그 유실 | 판정 기준에 없는 항목이다. 서빙한 카드 588,803건 중 65,224건(11.1%)의 서빙 로그를 저장하지 못했다. 기준 회차는 0건이다([`loss.txt`](captures/fault-F1/loss.txt), [`run.out`](captures/fault-F1/run.out)) |
| 요청 실패 | 유지 구간의 피드 71,994건 중 13,229건(18.4%)이 500 이었다. 노출 요청은 실패가 없었다([`k6-status.txt`](captures/fault-F1/k6-status.txt), [`result.json`](captures/fault-F1/result.json)) |
| 무부하 비교 | 부하 없이 같은 요청을 하니 6초 뒤 페일오버를 시작해 51초 만에 끝났다([`rds-events.txt`](captures/fault-F1-무부하/rds-events.txt)) |

설계는 60 ~ 120초 페일오버를 전제로 했다. 이 회차에서는 요청부터 페일오버를 끝낼 때까지 21분 40초가 걸렸다. 요청 앞뒤로 노출 저장이 밀려 노출의 40.8% 를 잃었고, 15:28 무렵부터 약 5분 동안 피드가 실패했다. 판정 정합은 지켜졌다. 노출 저장이 밀리기 시작한 때가 장애 요청 전후로 걸쳐 있어 유실이 장애 탓인지 이 환경의 한계 탓인지는 가르지 못했다(4장).

## 2. 시간 흐름

| 시각 | 일 | 근거 |
|---|---|---|
| 15:03:59 | 부하를 걸었다. 유지 구간은 15:09:01 부터다 | [`fault.txt`](captures/fault-F1/fault.txt), [`run.out`](captures/fault-F1/run.out) |
| 15:09 ~ 15:10 | 노출 요청이 초당 500건에 닿았다. 릴레이의 밀린 노출이 늘기 시작했다. 릴레이는 15:10 무렵 초당 약 480건까지 넘긴 뒤 줄기 시작했다. 같은 때 MySQL 이 처리한 쿼리가 초당 약 800건에서 400건으로 줄었고 느린 쿼리가 늘기 시작했다 | [API](captures/fault-F1/dashboards/2._서비스/2._API.png) "엔드포인트별 요청 수", [백그라운드 작업](captures/fault-F1/dashboards/2._서비스/3._백그라운드_작업.png) "릴레이별 미발행 건수", "릴레이별 발행 건수", [RDB](captures/fault-F1/dashboards/5._의존_시스템/1._RDB.png) "MySQL 이 처리한 쿼리 수", "느린 쿼리 수" |
| 15:12:01 | 페일오버를 요청했다. 릴레이가 넘긴 건수는 이 무렵 초당 50건 아래로 떨어져 15:13 부터 거의 0 이었다 | [`fault.txt`](captures/fault-F1/fault.txt), "릴레이별 발행 건수" |
| 15:12 ~ 15:27 | 노출 저장 워커의 작업 대기 시간이 늘어 15:32 에 약 8분이 됐다. 노출 저장 대기열은 첫 서버가 15:15 무렵, 둘째 서버가 15:18 무렵 가득 찼다. 대기열이 차서 버린 노출은 15:16 무렵부터 나왔다. 배치 서버가 DB 커넥션을 쥔 시간 p99 는 15:13 무렵부터 30초에 닿았다 | "워커별 작업 대기 시간", "워커별 대기열 사용률", [광고 서빙](captures/fault-F1/dashboards/3._도메인/1._광고_서빙.png) "저장하지 못한 노출 수", [애플리케이션 서버 자원](captures/fault-F1/dashboards/4._런타임/애플리케이션_서버_자원.png) "DB 커넥션을 쥐고 있던 시간 p99" |
| 15:14 ~ 15:25 | 릴레이 한 번이 1분 34초 ~ 2분 24초 걸렸다. 가장 긴 스팬은 `SELECT lunchcatch.impression_log`(46.6초, 1분 22초)와 `INSERT lunchcatch.deduction_result`(17.4초, 21.5초)다. 노출 저장 `INSERT lunchcatch.impression_log` 는 5.7 ~ 5.9초, 서빙 로그 `INSERT lunchcatch.serve_log` 는 7.2 ~ 10.2초 걸렸다 | [`traces/04`](captures/fault-F1/traces/04-background-ImpressionDispatchJob.dispatchPending/), [`traces/05`](captures/fault-F1/traces/05-background-ImpressionDispatchJob.dispatchPending/), [`traces/08`](captures/fault-F1/traces/08-background-impression-writer/), [`traces/09`](captures/fault-F1/traces/09-background-impression-writer/), [`traces/10`](captures/fault-F1/traces/10-background-serve-log-writer/) ~ [`12`](captures/fault-F1/traces/12-background-serve-log-writer/) |
| 15:27:45 | RDS 가 `Multi-AZ instance recovery started` 를 남겼다. 15:28 무렵부터 API 서버가 DB 커넥션을 얻지 못해 피드가 500 을 냈다. 노출 요청은 이 동안 0 으로 떨어졌다 | [`rds-events.txt`](captures/fault-F1/rds-events.txt), "엔드포인트별 5xx 비율", "엔드포인트별 요청 수 (초당)", "DB 커넥션을 얻지 못한 횟수 (분당)" |
| 15:28 ~ 15:31 | MySQL 지표 수집이 끊겼다. 노출 저장은 `INSERT lunchcatch.impression_log` 가 20초 걸려 실패했다 | [모니터링 상태](captures/fault-F1/dashboards/6._인프라/2._모니터링_상태.png) "모니터링 구성 요소의 수집 상태", [`traces/07`](captures/fault-F1/traces/07-background-impression-writer/) |
| 15:31:36 ~ 15:31:55 | `Multi-AZ instance activation started` 뒤 `DB instance restarted` 가 남았다. 노출 저장, 서빙 로그, 방문 기록 쓰기의 `ERROR` 가 15:31:5x 에 몰렸다 | [`rds-events.txt`](captures/fault-F1/rds-events.txt), 광고 서빙 "광고 서빙 경고와 오류 로그" |
| 15:32 ~ 15:33 | 피드 5xx 비율이 0 으로 돌아오고 노출 요청이 다시 들어왔다. 그래도 15:32:46 에 시작한 피드 3건이 `SELECT lunchcatch.member_profile` 에서 16.5초를 기다리다 500 으로 끝났다 | "엔드포인트별 5xx 비율", [`traces/01`](captures/fault-F1/traces/01-api-v1-feed-0.3/) ~ [`03`](captures/fault-F1/traces/03-api-v1-feed-0.3/) |
| 15:33:01 | RDS 가 메모리 부족을 알리고 `innodb_buffer_pool_size` 를 28,311,552 바이트(27MiB)로 낮췄다. 유지 구간이 끝났다 | [`rds-events.txt`](captures/fault-F1/rds-events.txt), [`run.out`](captures/fault-F1/run.out) |
| 15:33:08 | `DB instance restarted` 가 다시 남았다 | [`rds-events.txt`](captures/fault-F1/rds-events.txt) |
| 15:33:41 | `Multi-AZ instance failover completed`. 드라이버는 15:33:48 에 다시 `available` 을 확인했다 | [`rds-events.txt`](captures/fault-F1/rds-events.txt), [`fault.txt`](captures/fault-F1/fault.txt) |
| 15:39:11 | `Multi-AZ instance recovery completed. Pending failover or activation.` 가 남았다 | [`rds-events.txt`](captures/fault-F1/rds-events.txt) |
| 15:40:17 | 노출과 판정을 맞대 봤다. 유효 427,126건, 판정 427,126건, 밀린 것 0건이다 | [`fault.txt`](captures/fault-F1/fault.txt) |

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

트레이스 12개의 시각은 아래처럼 나뉜다. 장애 앞은 `traces/06`(15:05:00, 0.65초) 하나다. 나머지 11개는 장애 중이다. 이 회차의 유지 구간은 페일오버가 끝나기 전에 끝나 장애 뒤의 트레이스는 없다([`traces.txt`](captures/fault-F1/traces.txt)).

## 3. 판정

| 볼 것 | 기준 | 결과 | 판정 |
|---|---|---|---|
| 회복까지 걸린 시간 | 120초 이하 | 페일오버를 요청한 15:12:01 부터 피드 5xx 가 장애 앞 수준으로 돌아온 15:33 무렵까지 약 21분이다. RDS 가 페일오버를 끝낸 때(15:33:41)도 요청부터 21분 40초다 | **실패** |
| 노출 유실 | 1% 미만 | 239,988건(40.8%) | **실패** |
| 판정이 빠진 유효 노출 | 릴레이가 밀린 노출을 다 넘긴 뒤 0건 | 유효 427,126건 = 판정 427,126건, `pending` 0건 | 통과 |
| 판정이 둘인 유효 노출 | 0건 | `deduction_result` 의 `serve_id` 유일 키가 막는다. 판정 수가 유효 노출 수와 같다 | 통과 |

## 4. 설계와 다른 점

**부하 아래 페일오버가 20분 넘게 걸렸다.** 설계는 60 ~ 120초를 전제로 서버 메모리의 회원 정보(최대 30초)와 노출 대기열(서버마다 10,000건)로 버틴다고 적었다.

- 요청 뒤 15분 44초 동안 RDS 이벤트가 없었다. 그 뒤 recovery, activation, 재시작 두 번을 거쳐 15:33:41 에 페일오버를 끝냈다([`rds-events.txt`](captures/fault-F1/rds-events.txt)). 두 번째 재시작 7초 앞에 메모리 부족 이벤트가 있다. 두 이벤트의 인과는 이벤트만으로 가르지 못했다.
- 부하 없이 같은 요청을 하면 6초 뒤 시작해 51초 만에 끝났다(아래 무부하 비교). 장애 회차와 무부하 회차는 부하 말고도 시각, 앞선 회차, EBS 잔고가 다르다. 그래서 지연이 부하 때문일 가능성이 높지만 부하만의 몫으로 가르지는 못했다.
- 이 회차 폴더에는 `rds-error.log` 가 없다. 15분 동안 RDS 가 무엇을 기다렸는지 오류 로그로 볼 수 없었다.

**페일오버를 요청하기 전부터 노출 저장과 릴레이가 느려졌다.** 설계는 DB 가 멈춘 동안만 대기열에 쌓는다고 적었다.

- 릴레이가 넘긴 건수는 15:10 무렵부터 줄었고 MySQL 이 처리한 쿼리도 같은 때 반으로 줄었다. 느린 쿼리는 15:09 무렵부터 늘었다. 모두 15:12:01 요청 전이다([백그라운드 작업](captures/fault-F1/dashboards/2._서비스/3._백그라운드_작업.png), [RDB](captures/fault-F1/dashboards/5._의존_시스템/1._RDB.png)).
- 노출 저장 대기열은 요청 3 ~ 6분 뒤 가득 찼고 버린 233,466건은 15:16 ~ 15:28 에 나왔다. DB 가 연결을 받지 못한 15:28 보다 앞이다([광고 서빙](captures/fault-F1/dashboards/3._도메인/1._광고_서빙.png)).
- [기준 회차(F0)](adserving_장애_주입_시험.md#6-기준-회차-결과)도 장애 없이 초당 500건을 넘기다 16:40 에 릴레이가 초당 200건 남짓으로 줄었다. F0 의 대기열은 45% 를 넘지 않았다([F0 백그라운드 작업](captures/fault-F0/dashboards/2._서비스/3._백그라운드_작업.png)). 다만 F0 의 유지 구간은 10분이라 릴레이가 느려진 뒤 3분 51초만 보였다. F1 처럼 느려진 채로 20분을 버텼을 때 대기열이 찼을지는 F0 으로 알 수 없다.
- 회차를 시작할 때 EBS 대역폭 잔고가 F0 은 99%, F1 은 65%, 1차 회차는 44% 였다([F0 `run.out`](captures/fault-F0/run.out), [F1 `run.out`](captures/fault-F1/run.out), [1차 `run.out`](captures/fault-F1-1차/run.out)). RDS CPU 크레딧 잔고는 F0 과 F1 모두 0 이었다. F1 의 회차 중 잔고는 15:10 50%, 15:15 38%, 15:20 18%, 15:25 10% 로 줄었고, 페일오버로 호스트가 바뀐 뒤 15:35 에 94% 였다([`rds-ebs.txt`](captures/fault-F1/rds-ebs.txt)). 0 에 닿지 않아 디스크 대역폭이 줄지는 않았다. F0 은 16:45 에 65% 였다([F0 `rds-ebs.txt`](captures/fault-F0/rds-ebs.txt)).
- 그래서 이 유실이 페일오버 요청이 낸 것인지, 같은 환경에서 상한 부하를 오래 건 탓인지 가르지 못했다. 장애 요청 없이 유지 구간 24분, 같은 EBS 잔고로 F0 을 다시 돌리면 가를 수 있다.

**DB 가 연결을 받지 못한 동안 피드가 실패했다.** 설계는 서버 메모리의 회원에게는 피드가 나간다고 적었다. 15:28 무렵부터 15:32 무렵까지 피드가 거의 모두 500 이었다([API](captures/fault-F1/dashboards/2._서비스/2._API.png)). 유지 구간의 DB 커넥션 획득 시간 초과 13,270건은 피드 500 13,229건과 거의 같다([`run.out`](captures/fault-F1/run.out) 의 `hikari_timeout_inc`). 회원 정보를 메모리에 둔 30초를 넘긴 장애라 설계의 범위 밖이다. 15:32:46 의 피드 500 3건은 회원 조회(`MemberRepository.findById`) 안의 `SELECT lunchcatch.member_profile` 에서 16.5초를 기다렸다([`traces/01`](captures/fault-F1/traces/01-api-v1-feed-0.3/)).

**서빙 로그를 잃었다.** 설계와 판정 기준은 서빙 로그 유실을 다루지 않는다. 유지 구간에 65,224건(11.1%)을 저장하지 못했다. F0 은 0건이다([`loss.txt`](captures/fault-F1/loss.txt), [`run.out`](captures/fault-F1/run.out)).

### 무부하 비교

부하 없이 같은 요청을 한 번 했다. 캡처는 [`captures/fault-F1-무부하/`](captures/fault-F1-무부하/)에 있다.

| | 요청 → 시작 | 요청 → 끝 |
|---|---|---|
| 부하 없음(16:15:12 요청) | 6초 | 51초 |
| 부하 아래(15:12:01 요청) | 15분 44초 뒤 recovery 를 시작했고 failover started 는 남지 않았다 | 21분 40초 |

- 부하 없는 회차의 RDS 이벤트는 failover started(16:15:18), 재시작 두 번, failover completed(16:16:03)뿐이다. 부하 아래에서 난 recovery, activation, 메모리 부족은 없었다([`rds-events.txt`](captures/fault-F1-무부하/rds-events.txt)).
- 드라이버는 페일오버 앞뒤의 주 DB 를 `ap-northeast-2c -> ap-northeast-2c` 로 적었다([`fault.txt`](captures/fault-F1-무부하/fault.txt)). 부하 없는 회차도 주 DB 의 AZ 가 바뀌지 않았다고 적힌 것이다.
- 오류 로그에서 MySQL 은 16:15:31 에 시작해 16:15:34 에 연결을 받았다. XA 크래시 복구는 7ms 에 끝났다([`rds-error.log`](captures/fault-F1-무부하/rds-error.log)).
- 같은 로그에 `performance_schema=OFF` 가 있다.

### 1차 회차(회차 조건이 설계와 달랐다)

같은 날 11:16 에 돈 1차 회차는 결과로 쓰지 않는다. 캡처는 [`captures/fault-F1-1차/`](captures/fault-F1-1차/)에 있다.

- 유지 구간이 10분(11:21:13 ~ 11:31:13)이었다. 11:24:14 에 요청한 페일오버를 RDS 가 11:36:16 에 시작해 11:36:56 에 끝냈다. 부하는 그 전에 끝났다. 그 뒤에도 11:41 의 recovery, 11:45 의 activation, 11:47:11 ~ 11:47:56 의 두 번째 failover 가 이어졌다. 드라이버는 11:49:35 에 다시 `available` 을 확인했다([`rds-events.txt`](captures/fault-F1-1차/rds-events.txt), [`fault.txt`](captures/fault-F1-1차/fault.txt)).
- 그 회차에서 노출 299,770건 중 71,667건(23.9%)을 잃었다. 모두 대기열이 차서 버린 것이다. DB 가 멈추지 않았는데 노출 저장이 밀린 것은 재시험과 같은 모양이다. 피드와 노출의 실패는 없었고 판정이 빠진 유효 노출도 0건이다(유효 303,980 = 판정 303,980)([`loss.txt`](captures/fault-F1-1차/loss.txt), [`run.out`](captures/fault-F1-1차/run.out), [`fault.txt`](captures/fault-F1-1차/fault.txt)).

### 자료끼리 어긋난 것

- 밀린 노출의 최댓값이 `run.out` 은 445,772건이고 "릴레이별 미발행 건수" 패널은 약 22만 건에서 평평하다. 둘 다 유지 구간을 본 값이다. 어느 쪽이 맞는지 가르지 않았다.
- "엔드포인트별 5xx 비율" 은 15:33 무렵 0 이다. 그러나 15:32:46 에 시작한 피드 500 트레이스 3건이 있다. 분 단위 비율이 끝 무렵의 실패를 덜 보였을 수 있다.
- `fault.txt` 는 15:33:47 에 "RDS 가 페일오버를 시작했다: None" 이라 적었다. RDS 이벤트에 `failover started` 가 없어 드라이버가 시작 시각을 얻지 못한 것으로 보인다.

### 보지 못한 자료

- 이 회차의 `rds-error.log` 가 폴더에 없다. 프롬프트 8단계가 읽으라는 F1 자료다.
- 지금 결과 문서의 "DB 상태가 `rebooting` 이 됐지만 주 DB 는 요청을 계속 받았다" 의 근거(RDS 상태)가 폴더에 없다. 원격 조회를 하지 않아 확인하지 못했다.
- 장애 회차의 페일오버 앞뒤 AZ 를 적은 자료가 없다. 지금 결과 문서의 "같은 AZ 에서 다시 올렸다" 를 확인하지 못했다.
- 유지 구간이 15:33:01 에 끝나 페일오버가 끝난 15:33:41 뒤의 대시보드와 트레이스가 없다.
- `logs.png` 12장은 `logs.txt` 와 같은 내용이라 열지 않았다. 1차 회차의 대시보드와 트레이스 그림은 열지 않았다.
- CloudWatch 를 옮긴 패널(RDS CPU, 여유 메모리, 남은 저장 공간, ALB SLI, EC2 크레딧)은 규칙대로 근거로 쓰지 않았다.
- `hold-split.txt` 가 무엇을 둘로 나눈 값인지(앞과 뒤의 경계, 단위)를 폴더에서 알 수 없어 쓰지 않았다.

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
