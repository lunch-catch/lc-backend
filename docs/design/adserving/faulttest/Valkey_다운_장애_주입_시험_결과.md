# Valkey 다운 장애 주입 시험 결과

[장애 주입 시험](adserving_장애_주입_시험.md)의 F2 결과를 적는다. 조건과 판정 기준은 그 문서가 갖는다.

## 1. 요약

| 볼 것 | 결과 |
|---|---|
| 회차 | `fault-F2` 다. develop `939bf3e3` 으로 돌았다. `run.out` 의 `scenario 939bf3e` 와 트레이스 로그의 `version=939bf3e35e0e...` 가 같다([`run.out`](captures/fault-F2/run.out), [`traces/01-api-v1-feed-0.3/logs.txt`](captures/fault-F2/traces/01-api-v1-feed-0.3/logs.txt)). API 서버 3대로 묶었고 오토스케일링 활동은 없었다([`scaling.txt`](captures/fault-F2/scaling.txt)). 유지 구간은 14:31:50 ~ 14:41:50 이다([`result.json`](captures/fault-F2/result.json) 의 `hold`) |
| 차단 | API 서버 3대와 배치 서버 2대에서 Valkey 로 가는 연결을 14:34:46 에 끊고 14:37:02 에 되돌렸다. 계획의 120초보다 긴 136초 동안 끊겼다([`fault.txt`](captures/fault-F2/fault.txt)) |
| 요청 실패 | 피드와 노출 모두 0건이다. 피드 200 을 26,622번, 노출 202 를 266,220번 받았다([`k6-status.txt`](captures/fault-F2/k6-status.txt), [`result.json`](captures/fault-F2/result.json)) |
| 응답 시간 | 유지 구간 p99 를 서버는 피드 6.98초, 노출 2.12초로 쟀다. k6 는 피드 11.99초, 노출 8.36초로 쟀다([`result.json`](captures/fault-F2/result.json)). 장애 앞 구간의 p99 는 피드 0.348초, 노출 0.014초였다([`hold-split.txt`](captures/fault-F2/hold-split.txt)) |
| 보내지 못한 부하 | 끊긴 동안 k6 의 가상 사용자가 상한 2,000 에 닿아 피드 3,378번(노출 33,780건)을 보내지 못했다([`run.out`](captures/fault-F2/run.out) 의 `dropped_iterations`, [부하 시험](captures/fault-F2/dashboards/7._테스트/부하_시험.png)) |
| 노출 유실 | 0건이다. 202 를 받은 노출 265,491건 가운데 대기열이 차서 버린 것도, 쓰다 잃은 것도 없다([`loss.txt`](captures/fault-F2/loss.txt), [`loss-spec.txt`](captures/fault-F2/loss-spec.txt)) |
| 판정 | 회차 뒤 유효 노출 307,307건과 판정 307,307건이 같고 밀린 것은 0건이다([`fault.txt`](captures/fault-F2/fault.txt)) |
| 무효 노출 | 37,653건이 무효로 저장됐다([`fault.txt`](captures/fault-F2/fault.txt)). serve 기록을 쓰지 못한 카드와 serve 기록을 읽지 못한 노출이 함께 원인이라 둘을 가르지 못했다(4장) |

3장의 기준은 모두 넘었다. 피드와 노출은 실패하지 않고 통과했다. 하지만 끊긴 동안 피드는 Valkey 호출 일곱 번마다 1초씩 기다렸고, 그 피드들이 톰캣 스레드를 다 써서 Valkey 를 덜 부르는 노출까지 수 초씩 밀렸다(4장).

## 2. 시간 흐름

| 시각 | 일 | 근거 |
|---|---|---|
| 14:26:43 | k6 가 부하를 걸었다. 데우기와 램프업을 지나 14:31:50 에 유지 구간이 시작됐다 | [`fault.txt`](captures/fault-F2/fault.txt), [`구간.txt`](captures/fault-F2/구간.txt), [`result.json`](captures/fault-F2/result.json) |
| 14:30 ~ 14:34 | 장애 앞에도 바뀐 것이 있다. 피드 p99 가 14:30 무렵 1초 남짓 올랐고, Valkey 명령 지연의 최댓값이 14:31 ~ 14:33 에 200ms 남짓 올랐고, 30일 찜 캐시 히트율이 14:33 무렵 0% 에서 100% 로 올랐다. F0 에도 같은 모양이 있어 이 환경의 데우기 모양으로 본다 | [API](captures/fault-F2/dashboards/2._서비스/2._API.png), [인메모리 DB](captures/fault-F2/dashboards/5._의존_시스템/2._인메모리_DB.png), [광고 서빙](captures/fault-F2/dashboards/3._도메인/1._광고_서빙.png), [F0 API](captures/fault-F0/dashboards/2._서비스/2._API.png), [F0 인메모리 DB](captures/fault-F0/dashboards/5._의존_시스템/2._인메모리_DB.png), [F0 광고 서빙](captures/fault-F0/dashboards/3._도메인/1._광고_서빙.png) |
| 14:34:46 | Valkey 로 가는 연결을 끊었다. 드라이버가 정한 시각(14:34:43)보다 3초 늦다 | [`fault.txt`](captures/fault-F2/fault.txt) |
| 14:35 ~ 14:37:30 | Valkey 가 처리한 명령이 0 으로 떨어졌다. Valkey 호출이 1초 시간 제한(`RedisCommandTimeoutException: Command timed out after 1 second(s)`)에 걸려 serve 기록 읽기와 쓰기 실패가 분당 15,000건 남짓까지 올랐다. 캐시 장애로 피드 규칙을 건너뛴 횟수도 같은 때 올랐다 | "Valkey 가 처리한 명령 수 (초당)", "serve 기록 읽기, 쓰기 실패 (분당)", "캐시 장애로 피드 규칙을 건너뛴 횟수 (분당)", [`traces/01-api-v1-feed-0.3/logs.txt`](captures/fault-F2/traces/01-api-v1-feed-0.3/logs.txt) |
| 14:35 ~ 14:38 | 서버가 잰 처리 시간 p99 가 피드 7초 남짓, 노출 2초 남짓으로 올랐다. 서버마다 톰캣 스레드 200개가 다 찼고, 스레드를 기다리는 요청이 서버마다 최대 400 ~ 600개까지 쌓였다. 서버가 받은 노출은 초당 500건에서 170 ~ 210건으로 줄었다 | [API](captures/fault-F2/dashboards/2._서비스/2._API.png) 의 "엔드포인트별 처리 시간 p99", "엔드포인트별 요청 수 (초당)", [애플리케이션 서버 자원](captures/fault-F2/dashboards/4._런타임/애플리케이션_서버_자원.png) 의 "톰캣 스레드 수", "톰캣 스레드를 기다리는 요청 수" |
| 14:35 ~ 14:37:30 | k6 의 가상 사용자가 200 에서 상한 2,000 까지 늘었고, 보내지 못한 반복이 3,378번까지 쌓였다. k6 가 잰 응답 시간 p99 는 피드 14초, 노출 9초 남짓까지 올랐다 | [부하 시험](captures/fault-F2/dashboards/7._테스트/부하_시험.png), [`run.out`](captures/fault-F2/run.out) |
| 14:35:20 ~ 14:37:10 무렵 | 릴레이가 넘긴 노출이 0 이 됐다. 점유를 잡지 못한 경고(`ADSERVING_IMPRESSION_DISPATCH_LEASE_FAILED`)가 회차에서 155건 나왔고, 노출 정산 실패가 분당 60건 남짓 나왔다 | [백그라운드 작업](captures/fault-F2/dashboards/2._서비스/3._백그라운드_작업.png) 의 "릴레이별 발행 건수 (초당)", [광고 서빙](captures/fault-F2/dashboards/3._도메인/1._광고_서빙.png) 의 "노출 정산 실패 (분당)", [`run.out`](captures/fault-F2/run.out) |
| 14:35:30 ~ 14:38 | "만료되거나 없는 카드" 로 무효가 된 노출이 분당 13,000 ~ 14,500건 나왔다 | [광고 서빙](captures/fault-F2/dashboards/3._도메인/1._광고_서빙.png) 의 "무효 노출 수 (분당)" |
| 14:37:02 | 연결을 되돌렸다 | [`fault.txt`](captures/fault-F2/fault.txt) |
| 14:37:02 ~ 14:37:25 | 되돌린 뒤에도 Valkey 호출의 시간 제한 경고가 14:37:25 까지 나왔다. Valkey 에 새로 맺은 연결이 14:37:30 무렵 분당 80개까지 몰렸고, 열린 연결은 35개 남짓에서 90개로 늘었다 | [광고 서빙](captures/fault-F2/dashboards/3._도메인/1._광고_서빙.png) 의 "광고 서빙 경고와 오류 로그", [인메모리 DB](captures/fault-F2/dashboards/5._의존_시스템/2._인메모리_DB.png) 의 "Valkey 에 새로 맺은 연결 수 (분당)", "Valkey 에 열려 있는 연결 수" |
| 14:37:30 ~ 14:38:15 | 톰캣 스레드를 기다리던 요청이 14:37:40 무렵 다 빠졌다. k6 가 밀린 반복을 보내 서버가 받은 노출이 14:37:45 무렵 초당 720건 남짓까지 올랐다. 서버가 잰 p99 는 14:38:15 무렵 장애 앞 수준으로 돌아왔다 | [애플리케이션 서버 자원](captures/fault-F2/dashboards/4._런타임/애플리케이션_서버_자원.png), [API](captures/fault-F2/dashboards/2._서비스/2._API.png) |
| 14:37:30 ~ 14:39:30 | 노출 저장 대기열이 서버마다 30 ~ 44% 까지 찼다가 14:39:30 무렵 비었다. 노출 저장 워커가 기다린 시간이 14:38 무렵 26초까지 올랐다가 14:39:20 무렵 1초 아래로 내려갔다 | [백그라운드 작업](captures/fault-F2/dashboards/2._서비스/3._백그라운드_작업.png) 의 "워커별 대기열 사용률", "워커별 작업 대기 시간", [`result.json`](captures/fault-F2/result.json) 의 `adserving.impression-write` |
| 14:37:48 ~ 14:41:45 | 밀린 노출이 늘어 14:41:30 무렵 55,604건이 됐다. 릴레이는 14:38 ~ 14:39 에 초당 200건 남짓, 14:40 무렵 초당 650건까지 넘겼다가 14:40:30 부터 초당 100건 아래로 줄었다. 14:40:30 부터 노출 저장 워커가 기다린 시간이 다시 8초 남짓으로 올랐다 | "릴레이별 미발행 건수", "릴레이별 발행 건수 (초당)", "워커별 작업 대기 시간", [`result.json`](captures/fault-F2/result.json) 의 `impression_dispatch_backlog_max` |
| 14:41:26 | 릴레이 한 번이 34.2초 걸렸다. 정산 판정 쓰기(`INSERT lunchcatch.deduction_result`)가 15.07초, 노출 읽기(`SELECT lunchcatch.impression_log`)가 12.78초였다. 14:41:32 에 커넥션 누수 감지 경고가 나왔다 | [`traces/07-.../trace.png`](captures/fault-F2/traces/07-background-ImpressionDispatchJob.dispatchPending/trace.png), [`traces/07-.../logs.txt`](captures/fault-F2/traces/07-background-ImpressionDispatchJob.dispatchPending/logs.txt) |
| 14:41:38 ~ 14:41:39 | 노출 저장이 두 번 실패해 묶음을 다시 시도했다(`ADSERVING_IMPRESSION_WRITE_FAILED rowCount=500 fallback=RETRY_BATCH`). F0 에도 5번 나왔다 | [광고 서빙](captures/fault-F2/dashboards/3._도메인/1._광고_서빙.png) 의 "광고 서빙 경고와 오류 로그", [F0 `run.out`](captures/fault-F0/run.out) |
| 14:41:50 | 유지 구간이 끝났다 | [`구간.txt`](captures/fault-F2/구간.txt) |
| 14:49:15 | 노출과 판정을 맞대 봤다. 유효 307,307건, 판정 307,307건, 밀린 것 0건이다 | [`fault.txt`](captures/fault-F2/fault.txt) |

![fault-F2 백그라운드 작업](captures/fault-F2/dashboards/2._서비스/3._백그라운드_작업.png)
![fault-F2 API](captures/fault-F2/dashboards/2._서비스/2._API.png)

| 분류 | 대시보드 |
|---|---|
| 개요 | [시스템 개요](captures/fault-F2/dashboards/1._개요/시스템_개요.png) |
| 서비스 | [SLI](captures/fault-F2/dashboards/2._서비스/1._SLI.png) |
| 도메인 | [광고 서빙](captures/fault-F2/dashboards/3._도메인/1._광고_서빙.png) |
| 런타임 | [애플리케이션 서버 자원](captures/fault-F2/dashboards/4._런타임/애플리케이션_서버_자원.png) |
| 의존 시스템 | [RDB](captures/fault-F2/dashboards/5._의존_시스템/1._RDB.png), [인메모리 DB](captures/fault-F2/dashboards/5._의존_시스템/2._인메모리_DB.png), [외부 연동](captures/fault-F2/dashboards/5._의존_시스템/3._외부_연동.png) |
| 인프라 | [호스트](captures/fault-F2/dashboards/6._인프라/1._호스트.png), [모니터링 상태](captures/fault-F2/dashboards/6._인프라/2._모니터링_상태.png) |
| 테스트 | [부하 시험](captures/fault-F2/dashboards/7._테스트/부하_시험.png) |

기준을 넘은 트레이스는 [`traces.txt`](captures/fault-F2/traces.txt)가 고른 목록이다. 트레이스가 든 때는 아래와 같다.

| 트레이스 | 시각 | 구간 | 본 것 |
|---|---|---|---|
| 01 ~ 03 피드 | 14:35:56, 14:36:02, 14:36:24 | 장애 중 | 7.2 ~ 7.3초 걸렸다. 가장 긴 스팬도 DB 쿼리 26ms 다. 로그에 1초 간격으로 Valkey 시간 제한 경고가 일곱 번 찍혔다 |
| 04 ~ 06 노출 | 14:36:49 ~ 14:36:54 | 장애 중 | 2.06 ~ 2.07초 걸렸다. 루트 스팬 하나뿐이다. 로그에 액세스 토큰 검사와 serve 기록 읽기(`fallback=TREAT_AS_MISSING`)의 시간 제한 경고가 1초 간격으로 찍혔다 |
| 07 릴레이 | 14:41:26 | 장애 뒤 | 34.2초 걸렸다. 정산 판정 쓰기 15.07초와 노출 읽기 12.78초가 길었다 |
| 08, 09 릴레이 | 14:30:09, 14:33:27 | 장애 앞 | 4.05초, 1.17초 걸렸다 |
| 10 ~ 12 노출 저장 | 14:30:05, 14:31:46, 14:31:41 | 장애 앞 | 0.37 ~ 0.64초 걸렸다. 가장 긴 스팬은 `INSERT lunchcatch.impression_log` 다 |
| 13 ~ 15 서빙 로그 저장 | 14:33:40, 14:31:44, 14:34:33 | 장애 앞 | 0.23 ~ 0.38초 걸렸다 |

노출 저장 워커가 26초 기다린 14:38 무렵의 트레이스는 고른 목록에 없다.

## 3. 판정

| 볼 것 | 기준 | 결과 | 판정 |
|---|---|---|---|
| 회복까지 걸린 시간 | 피드와 노출의 5xx 가 장애 앞 수준으로 돌아온다 | 5xx 가 장애 내내 0 이라 장애 앞 수준을 벗어나지 않았다([API](captures/fault-F2/dashboards/2._서비스/2._API.png) 의 "엔드포인트별 5xx 비율", [`result.json`](captures/fault-F2/result.json)) | 통과 |
| 노출 유실 | 장애가 든 유지 구간 전체에서 1% 미만이다 | 202 를 받은 265,491건 가운데 0건을 잃었다([`loss.txt`](captures/fault-F2/loss.txt)) | 통과 |
| 판정이 빠진 유효 노출 | 릴레이가 밀린 노출을 다 넘긴 뒤 0건이다 | 유효 307,307건과 판정 307,307건이 같고 `pending` 이 0 이다([`fault.txt`](captures/fault-F2/fault.txt)) | 통과 |
| 판정이 둘인 유효 노출 | 0건이다. `deduction_result` 의 `serve_id` 유일 키가 막는다 | 스키마가 막는다. `BILLED` 307,307건이 유효 노출 수와 같다([`fault.txt`](captures/fault-F2/fault.txt)) | 통과 |
| 캐시 우회 | F2 에서 `use` 마다 오르고 피드의 5xx 는 장애 앞 수준이다 | 14:35 ~ 14:38 에 피드 필터 캐시, 30일 찜 캐시, 피드 요청 제한, 캠페인 노출 상한, 같은 카드 노출 횟수 제한이 올랐다. "당일 제외한 카드" 는 그림에서 다른 선에 가려 오른지 가르지 못했다. 피드 5xx 는 0 이다([광고 서빙](captures/fault-F2/dashboards/3._도메인/1._광고_서빙.png) 의 "캐시 장애로 피드 규칙을 건너뛴 횟수 (분당)") | 통과. "당일 제외한 카드" 는 확인하지 못했다 |

## 4. 설계와 다른 점

**피드는 통과했지만 Valkey 호출 일곱 번을 1초씩 기다려 7초 넘게 걸렸다.** 장애가 낸 것이다. F0 의 유지 구간 뒤쪽 피드 p99 는 0.352초다([`captures/fault-F0/hold-split.txt`](captures/fault-F0/hold-split.txt)).

- 장애 처리 설계는 Valkey 가 느려지면 피드가 호출마다 최대 1초 늦어지고 피드는 Valkey 를 네 번 부른다고 적었다([장애 처리 설계](../adserving_장애_처리_설계.md) "응답 지연" 행).
- 트레이스의 로그로는 피드 하나가 1초 간격으로 일곱 번 시간 제한에 걸렸다. 액세스 토큰 검사(`AUTH_ACCESS_TOKEN_VALID_AFTER_CHECK_FAILED`), 요청 제한, 피드 상태 읽기, 피드 상태 쓰기 두 번(`feedFilter`, `feedWishes`), 내려준 횟수 쓰기, serve 기록 쓰기다([`traces/01-api-v1-feed-0.3/logs.txt`](captures/fault-F2/traces/01-api-v1-feed-0.3/logs.txt), [`02`](captures/fault-F2/traces/02-api-v1-feed-0.3/logs.txt), [`03`](captures/fault-F2/traces/03-api-v1-feed-0.3/logs.txt)). 일곱 번 가운데 액세스 토큰 검사는 광고 서빙 밖의 호출이다.
- Valkey 를 기다린 시간은 스팬으로 남지 않는다. 트레이스 그림에는 DB 스팬 사이의 빈 칸으로만 보인다([`traces/01-.../trace.png`](captures/fault-F2/traces/01-api-v1-feed-0.3/trace.png)).
- Valkey 가 실패했을 때 남은 호출을 건너뛸지는 설계에서 정한다.

**피드가 톰캣 스레드를 다 써서 노출도 밀렸다.** 장애가 낸 것이다. F0 에서는 톰캣 스레드를 기다린 요청이 최대 22개 남짓이었다([F0 애플리케이션 서버 자원](captures/fault-F0/dashboards/4._런타임/애플리케이션_서버_자원.png)).

- 노출은 액세스 토큰 검사와 serve 기록 읽기에서 1초씩, 모두 2초를 기다렸다([`traces/04-api-v1-impressions-0.5/logs.txt`](captures/fault-F2/traces/04-api-v1-impressions-0.5/logs.txt)). 서버가 잰 노출 p99 2.12초가 이와 맞는다.
- 끊긴 동안 서버마다 톰캣 스레드 200개가 다 찼고 스레드를 기다리는 요청이 400 ~ 600개 쌓였다([애플리케이션 서버 자원](captures/fault-F2/dashboards/4._런타임/애플리케이션_서버_자원.png)). 서버가 잰 처리 시간은 톰캣 대기를 빼고 잰다([API](captures/fault-F2/dashboards/2._서비스/2._API.png) 의 절 제목). 그래서 k6 가 잰 p99(피드 11.99초, 노출 8.36초)가 서버가 잰 p99 보다 5 ~ 6초 길다.
- 장애 처리 설계는 DB 를 기다리는 요청이 톰캣 스레드를 다 쓰는 경우만 따졌다([장애 처리 설계](../adserving_장애_처리_설계.md) "DB 를 기다리는 요청과 톰캣 스레드"). 같은 계산을 Valkey 에 대면 서버 한 대에 노출 초당 약 167건이 2초씩, 피드 초당 약 17건이 7초씩 스레드를 쥐어 스레드가 약 450개 필요하다. 이 값은 셈한 것이고 설계 문서에는 없다.

**serve 기록을 읽지 못한 노출이 무효가 됐는지 가르지 못했다.** 설계는 serve 기록을 쓰지 못한 카드의 노출이 무효라고 적었다([계획 문서](adserving_장애_주입_시험.md) 2장).

- 무효 노출은 37,653건이다([`fault.txt`](captures/fault-F2/fault.txt)). serve 기록 쓰기 실패는 3,695번이고 한 번에 카드 10장이라 36,950장이다. serve 기록 읽기 실패는 32,122번이다([`run.out`](captures/fault-F2/run.out), [`traces/01-.../logs.txt`](captures/fault-F2/traces/01-api-v1-feed-0.3/logs.txt) 의 `cardCount=10`).
- 노출의 serve 기록 읽기 실패는 `fallback=TREAT_AS_MISSING` 으로 남았다([`traces/04-.../logs.txt`](captures/fault-F2/traces/04-api-v1-impressions-0.5/logs.txt)). 기록이 있는 카드의 노출도 읽기가 시간 제한에 걸리면 없는 카드로 다뤄졌을 수 있다. 그렇다면 과금될 노출이 무효가 된 것이다.
- 무효 노출은 모두 "만료되거나 없는 카드" 로 분류됐다([광고 서빙](captures/fault-F2/dashboards/3._도메인/1._광고_서빙.png) 의 "무효 노출 수 (분당)"). 이 분류로는 두 원인을 가르지 못한다.

**되돌린 뒤 약 23초 동안 Valkey 호출이 계속 실패했다.** 장애가 낸 것이다. 연결을 14:37:02 에 되돌렸는데 시간 제한 경고가 14:37:25 까지 나왔다. 새 연결은 14:37:30 무렵에 몰렸다([광고 서빙](captures/fault-F2/dashboards/3._도메인/1._광고_서빙.png), [인메모리 DB](captures/fault-F2/dashboards/5._의존_시스템/2._인메모리_DB.png)). 앱이 다시 연결하기까지 걸린 시간인지, 톰캣에 밀려 있던 요청이 늦게 돈 것인지 가르지 못했다.

**끊긴 동안 k6 가 조건의 부하를 다 보내지 못했다.** 장애가 낸 것이다. F0 은 가상 사용자가 200 을 넘지 않았고 보내지 못한 반복이 없다([F0 `run.out`](captures/fault-F0/run.out)). F2 는 가상 사용자가 상한 2,000 에 닿아 피드 3,378번(유지 구간 피드의 11%)을 보내지 못했다([`run.out`](captures/fault-F2/run.out), [부하 시험](captures/fault-F2/dashboards/7._테스트/부하_시험.png)). 끊긴 동안의 실제 부하는 조건의 초당 피드 50건보다 작았다. 유실 기준은 받은 노출에 대한 비율이라 판정은 바뀌지 않는다.

**릴레이가 되돌린 뒤 부하가 끝날 때까지 따라잡지 못한 것은 F0 에도 있다.** 이 환경의 한계와 장애가 낸 몫을 가르지 못했다.

- F0 도 장애 없이 유지 구간 뒤쪽에 릴레이가 초당 200건 남짓으로 줄어 밀린 노출이 69,863건까지 쌓였다([계획 문서](adserving_장애_주입_시험.md#6-기준-회차-결과)). F2 의 최대 55,604건은 F0 보다 적다. F2 는 k6 가 노출 33,780건을 덜 보냈다.
- 노출 저장 워커의 대기 26초도 F0 의 27.3초와 크기가 같다([`result.json`](captures/fault-F2/result.json), [F0 `result.json`](captures/fault-F0/result.json)). F2 는 되돌린 직후인 14:38 에 올랐고 F0 은 16:40 뒤에 올랐다. 때가 다르지만 크기로는 장애의 몫을 가르지 못한다.
- 14:41:26 의 릴레이 한 번은 34.2초 걸렸고 커넥션 누수 감지 경고가 나왔다([`traces/07-.../logs.txt`](captures/fault-F2/traces/07-background-ImpressionDispatchJob.dispatchPending/logs.txt)). F0 의 릴레이 트레이스는 가장 긴 것이 1.85초다([F0 `traces.txt`](captures/fault-F0/traces.txt)). 트레이스를 고른 때가 회차마다 달라 이 차이가 장애에서 왔는지 가르지 못했다.

### 1차 회차(회차 조건이 설계와 달랐다)

같은 날 10:36 에 돈 1차 회차는 결과로 쓰지 않는다. 캡처는 [`captures/fault-F2-1차/`](captures/fault-F2-1차/)에 있다.

- 10:44:38 에 끊은 Valkey 를 120초 뒤가 아니라 회차가 끝난 11:05:42 에 되돌렸다([`fault-F2-1차/fault.txt`](captures/fault-F2-1차/fault.txt)). 유지 구간의 남은 약 6분 내내 Valkey 가 끊겨 있었고 회복은 부하 아래에서 보지 못했다.
- `run` 이 127 로 끝났다. 앱 지표 수집이 10칸 빠졌고 대시보드 12장 가운데 8장을 찍지 못했다([`fault-F2-1차/run.out`](captures/fault-F2-1차/run.out)).
- 회차 중 지표로는 피드 p99 13.65초, 노출 p99 9.02초, 실패율 피드 3.50%, 노출 5.85% 다. 실패한 요청은 k6 의 시간 제한 60초에 걸렸다. 노출 61,514건을 대기열이 차서 버렸다([`fault-F2-1차/run.out`](captures/fault-F2-1차/run.out)).
- 판정이 빠진 유효 노출은 0건이다(유효 157,839 = 판정 157,839).

### 보지 못한 자료와 쓰지 않은 자료

- ALB 에서 잰 패널은 근거로 쓰지 않았다. [SLI](captures/fault-F2/dashboards/2._서비스/1._SLI.png) 전체와 [API](captures/fault-F2/dashboards/2._서비스/2._API.png) 의 "로드밸런서(ALB)가 잰 값" 절이다. 이 절의 선은 14:39 ~ 14:40 에서 끊겨 회차 끝까지 오지 않는다. CloudWatch 를 직접 조회한 값은 폴더에 없다.
- RDS CPU, RDS 여유 메모리, Valkey 명령 처리 스레드의 CPU, EC2 크레딧 패널도 쓰지 않았다. `run.out` 의 `rds_CPUCreditBalance` 는 F0 과 F2 모두 0.0 이다.
- 트레이스의 `logs.png` 는 열지 않고 같은 내용의 `logs.txt` 를 읽었다. 08 ~ 15 의 로그는 0줄이다.
- 노출 저장 워커가 26초 기다린 14:38 무렵의 트레이스는 없다. 고른 노출 저장과 서빙 로그 저장 트레이스는 모두 장애 앞이다.
- `fault-F2-1차` 는 대시보드 4장만 있고 `loss.txt` 와 `traces/` 가 없다.

### 자료끼리 어긋난 곳

- "릴레이별 미발행 건수" 는 14:35 ~ 14:37:48 에 0 이다. 같은 때 "릴레이별 발행 건수 (초당)" 는 0 이고 "릴레이별 가장 오래된 미발행 건의 대기 시간" 은 2.6분까지 올랐다. 미발행이 쌓였어야 하는 때에 건수 패널만 0 이다.
- "릴레이별 미발행 건수" 의 마지막 점은 14:41:30 의 55,604건에서 14:41:45 무렵 0 으로 떨어진다. 그때 릴레이가 넘긴 노출은 초당 100건 아래라 15초에 55,604건을 넘길 수 없다. 밀린 것이 0 이 된 근거는 14:49:15 의 `pending 0` 뿐이다([`fault.txt`](captures/fault-F2/fault.txt)).
- 서버가 받은 202 는 265,491건이고([`loss.txt`](captures/fault-F2/loss.txt)) k6 가 받은 202 는 266,220건이다([`k6-status.txt`](captures/fault-F2/k6-status.txt)). 서버 쪽 값은 `increase` 의 보간값이고 구간의 끝도 다를 수 있다.

## 5. 경고 로그

`run` 이 회차 구간의 `ADSERVING_` 경고와 오류를 이벤트별로 세어 이 절의 표에 적는다(#1094).

| 회차 | 수준 | 이벤트 | 건수 |
|---|---|---|---|
| fault-F2 | WARN | ADSERVING_FEED_SERVE_RECORD_READ_FAILED | 32122 |
| fault-F2 | WARN | ADSERVING_FEED_STATE_WRITE_FAILED | 7546 |
| fault-F2 | WARN | ADSERVING_FEED_RATE_LIMIT_FAILED | 4142 |
| fault-F2 | WARN | ADSERVING_FEED_SERVE_FREQUENCY_WRITE_FAILED | 4096 |
| fault-F2 | WARN | ADSERVING_FEED_STATE_READ_FAILED | 3798 |
| fault-F2 | WARN | ADSERVING_FEED_SERVE_RECORD_WRITE_FAILED | 3695 |
| fault-F2 | WARN | ADSERVING_IMPRESSION_DISPATCH_LEASE_FAILED | 155 |
| fault-F2 | WARN | ADSERVING_FEED_IMPRESSION_COUNT_INCREMENT_FAILED | 36 |
| fault-F2 | ERROR | ADSERVING_IMPRESSION_WRITE_FAILED | 2 |
| fault-F2 | 수집 | APP_SCRAPE_MISSED | 0 |
| fault-F2 | 수집 | BATCH_SCRAPE_MISSED | 0 |
