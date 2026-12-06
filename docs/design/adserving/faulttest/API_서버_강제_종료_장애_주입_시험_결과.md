# API 서버 프로세스 강제 종료 장애 주입 시험 결과

[장애 주입 시험](adserving_장애_주입_시험.md)의 F3 결과를 적는다. 조건과 판정 기준은 그 문서가 갖는다.

## 1. 요약

| 볼 것 | 결과 |
|---|---|
| 회차 | `fault-F3`. develop `939bf3e3`, API 서버 3대로 묶고 헬스체크 교체를 멈췄다. 초당 피드 50건이다. 유지 구간은 13:21:17 ~ 13:31:17 이다 |
| 강제 종료 | API 서버 `i-0a8f415ca1095b870` 의 자바를 13:24:16 에 `kill -9` 했다. 재시작 정책이 20초 안에 다시 띄웠다 |
| 판정 | 회차 뒤 유효 노출 351,435건과 판정 351,435건이 같다. 밀린 것은 0건이다 |
| 노출 유실 | **기준(1% 미만)을 넘었다.** 202 를 받은 노출 373,842건 중 351,513건(유효 351,435, 무효 78)이 저장돼 22,329건(6.0%)을 잃었다. 죽은 서버의 대기열에 있던 몫보다 다른 서버의 대기열이 차서 버린 몫이 크다 |
| 요청 실패 | 피드 245건(0.81%), 노출 1,628건(0.54%). 로드밸런서가 죽은 서버로 보내 502 를 낸 요청이다. 앱이 낸 5xx 는 없다 |

설계대로 재시작 정책이 다시 띄웠고 판정은 정확했다. 하지만 다시 뜬 뒤 릴레이와 노출 저장이 함께 밀려 설계가 말한 몫보다 훨씬 많은 노출을 잃었다(4장).

## 2. 시간 흐름

| 시각 | 일 | 근거 |
|---|---|---|
| 13:16:15 | 부하를 걸었다. 유지 구간은 13:21:17 부터다 | `fault.txt`, `구간.txt` |
| 13:24:16 | 자바를 `kill -9` 했다 | `fault.txt` |
| 13:24:36 | 재시작 정책이 컨테이너를 다시 띄운 것을 확인했다(재시작 1번) | `fault.txt` |
| 13:24 ~ 13:25 | 로드밸런서가 그 서버를 비정상으로 보고 2대로 보냈다. 그 사이 로드밸런서가 직접 낸 502 가 약 1,900건이다. 13:25 에 3대가 정상으로 돌아왔다 | API 대시보드의 "API 서버 수", "ALB 가 직접 낸 5xx 응답 수" |
| 13:24 ~ 13:27 | 피드 p99 가 1.8초에서 다시 뜬 서버가 데워지는 13:26 에 6.4초까지 올랐다가 13:27 에 돌아왔다 | API 대시보드의 "엔드포인트별 처리 시간 p99" |
| 13:24 ~ 13:31 | 릴레이의 넘김이 초당 500건에서 100건 남짓으로 떨어져 밀린 노출이 10만 건을 넘었다. 노출 저장 워커가 기다린 시간이 2분까지 늘었다 | 백그라운드 작업 대시보드의 "릴레이별 발행 건수", "릴레이별 미발행 건수", "워커별 작업 대기 시간" |
| 13:27 ~ 13:31 | 노출 저장 대기열이 서버 둘에서 가득 찼고 13:30 무렵 셋째 서버도 찼다 | "워커별 대기열 사용률" |
| 13:31:17 | 유지 구간이 끝났다 | `구간.txt` |
| 13:36:33 | 노출과 판정을 맞대 봤다. 유효 351,435건, 판정 351,435건, 밀린 것 0건이다. 그 사이 밀린 노출은 최대 203,931건까지 쌓였다 | `fault.txt`, `run.out` |

![fault-F3 백그라운드 작업](captures/fault-F3/dashboards/2._서비스/3._백그라운드_작업.png)
![fault-F3 API](captures/fault-F3/dashboards/2._서비스/2._API.png)

| 분류 | 대시보드 |
|---|---|
| 개요 | [시스템 개요](captures/fault-F3/dashboards/1._개요/시스템_개요.png) |
| 서비스 | [SLI](captures/fault-F3/dashboards/2._서비스/1._SLI.png) |
| 도메인 | [광고 서빙](captures/fault-F3/dashboards/3._도메인/1._광고_서빙.png) |
| 런타임 | [애플리케이션 서버 자원](captures/fault-F3/dashboards/4._런타임/애플리케이션_서버_자원.png) |
| 의존 시스템 | [RDB](captures/fault-F3/dashboards/5._의존_시스템/1._RDB.png), [인메모리 DB](captures/fault-F3/dashboards/5._의존_시스템/2._인메모리_DB.png), [외부 연동](captures/fault-F3/dashboards/5._의존_시스템/3._외부_연동.png) |
| 인프라 | [호스트](captures/fault-F3/dashboards/6._인프라/1._호스트.png), [모니터링 상태](captures/fault-F3/dashboards/6._인프라/2._모니터링_상태.png) |
| 테스트 | [부하 시험](captures/fault-F3/dashboards/7._테스트/부하_시험.png) |

기준을 넘은 트레이스는 [`traces.txt`](captures/fault-F3/traces.txt)가 고른 목록이고 그림과 로그는 [`traces/`](captures/fault-F3/traces/)에 있다.

## 3. 판정

| 볼 것 | 기준 | 결과 | 판정 |
|---|---|---|---|
| 회복까지 걸린 시간 | 피드와 노출의 5xx 가 장애 앞 수준으로 돌아온다 | 502 는 13:24 ~ 13:25 에만 났다. 죽인 때부터 약 1분이다 | 통과 |
| 노출 유실 | 1% 미만 | 22,329건(6.0%) | **실패** |
| 판정이 빠진 유효 노출 | 릴레이가 밀린 노출을 다 넘긴 뒤 0건 | 유효 351,435건 = 판정 351,435건, 밀린 것 0건 | 통과 |
| 판정이 둘인 유효 노출 | 0건 | 판정 수가 유효 노출 수를 넘지 않았다 | 통과 |

## 4. 설계와 다른 점

**죽은 서버의 몫보다 훨씬 많이 잃었다.** 장애 처리 설계는 그 서버의 대기열에 있던 노출만 잃는다고 적었다.

- 대기열이 차서 버린 노출이 약 19,260건이다(`adserving_impression_dropped_total`). 나머지 약 3,000건이 죽은 서버의 대기열과 저장 중이던 묶음에 있던 몫으로 본다.
- 버린 것은 다시 띄운 뒤인 13:27 부터다. 릴레이의 넘김이 줄고 노출 저장 워커의 대기가 2분까지 늘었다. F4 와 같은 모양이고 더 크다. 노출 저장과 릴레이의 묶음 쓰기가 같은 DB 를 다툰 것으로 본다. 이 회차가 끝난 뒤 DB 의 EBS 대역폭 잔고가 16% 였다. 회차 중에 잔고가 줄어 디스크가 느려졌을 수 있다.
- 서버별 지표 원본은 환경을 다시 띄우며 지워져 어느 서버가 얼마를 버렸는지는 가르지 못했다.

**Valkey 를 읽지 못한 피드가 있었다.** Valkey 는 멈추지 않았는데 `ADSERVING_FEED_SERVE_RECORD_READ_FAILED` 가 78건 났고 같은 수의 노출이 무효(78건)로 저장됐다. 다시 뜬 서버가 Valkey 연결을 맺는 동안의 실패로 짐작한다. 회차의 로그 원본이 환경과 함께 지워져 확인하지 못했다. 다음 회차에서 로그를 남겨 확인한다.

**로드밸런서가 죽은 서버로 요청을 보냈다.** 헬스체크가 실패하기까지 약 1분 동안 502 가 났다(피드 245건, 노출 1,628건). 강제 종료에서는 피할 수 없는 몫이다.

### 1차 회차(회차 조건이 설계와 달랐다)

같은 날 09:35 에 돈 1차 회차는 결과로 쓰지 않는다. 캡처는 [`captures/fault-F3-1차/`](captures/fault-F3-1차/)에 있다.

- 호스트에서 자바에 `kill -9` 를 보내는 것이 막혀(Permission denied) `docker kill -s KILL` 로 죽였다. Docker 는 이것을 사람이 멈춘 것으로 보아 재시작 정책으로 다시 띄우지 않았고, 약 1분 뒤 손으로 띄웠다. 막힌 까닭은 SSM 에이전트가 AppArmor 에 묶여 `docker-default` 로 묶인 컨테이너에 신호를 보내지 못한 것이다. `systemd-run` 을 거쳐 보내게 고쳤다.
- `fault.sh` 가 헬스체크 교체를 멈춘 뒤 부른 `reset` 이 교체를 다시 켜, 오토스케일링 그룹이 죽인 서버를 09:44:07 에 종료하고 새 서버로 바꿨다. F4 와 같이 고쳤다.
- 그 회차에서 노출 220,271건 중 104,842건(47.6%)과 서빙 로그 19,698건(8.9%)을 잃었다. 피드 500 이 7,664건, 502 가 노출 1,851건, 피드 323건이다. 판정이 빠진 유효 노출은 0건이다(유효 176,245 = 판정 176,245, 손으로 셌다).
- 경고 로그는 `ADSERVING_IMPRESSION_WRITE_FAILED` 130건, `ADSERVING_FEED_SERVE_LOG_WRITE_FAILED` 47건, `ADSERVING_FEED_VISIT_WRITE_FAILED` 44건, `ADSERVING_CANDIDATE_CACHE_RELOAD_FAILED` 9건, `ADSERVING_IMPRESSION_BACKLOG_COUNT_FAILED` 8건, `ADSERVING_IMPRESSION_DISPATCH_FAILED` 8건, 지표 수집 실패 74칸이다.
- 그 회차가 끝날 무렵인 09:55 에 RDS 가 스스로 페일오버했다("The RDS Multi-AZ primary instance is busy and unresponsive").

## 5. 경고 로그

`run` 이 회차 구간의 `ADSERVING_` 경고와 오류를 이벤트별로 세어 이 절의 표에 적는다(#1094).

| 회차 | 수준 | 이벤트 | 건수 |
|---|---|---|---|
| fault-F3 | WARN | ADSERVING_FEED_SERVE_RECORD_READ_FAILED | 78 |
| fault-F3 | WARN | ADSERVING_FEED_STATE_READ_FAILED | 30 |
| fault-F3 | WARN | ADSERVING_FEED_STATE_WRITE_FAILED | 26 |
| fault-F3 | ERROR | ADSERVING_IMPRESSION_WRITE_FAILED | 19 |
| fault-F3 | WARN | ADSERVING_FEED_RATE_LIMIT_FAILED | 16 |
| fault-F3 | WARN | ADSERVING_FEED_SERVE_FREQUENCY_WRITE_FAILED | 13 |
| fault-F3 | WARN | ADSERVING_FEED_IMPRESSION_COUNT_INCREMENT_FAILED | 1 |
| fault-F3 | 수집 | APP_SCRAPE_MISSED | 2 |
| fault-F3 | 수집 | BATCH_SCRAPE_MISSED | 0 |
