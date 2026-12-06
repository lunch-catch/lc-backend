# API 서버 프로세스 강제 종료 장애 주입 시험 결과

[장애 주입 시험](adserving_장애_주입_시험.md)의 F3 결과를 적는다. 조건과 판정 기준은 그 문서가 갖는다.

## 1. 요약

| 볼 것 | 결과 |
|---|---|
| 회차 | `fault-F3`. develop `939bf3e3`, API 서버 3대로 묶고 헬스체크 교체를 멈췄다([`scaling.txt`](captures/fault-F3/scaling.txt) 는 활동 없음). 초당 피드 50건이다. 유지 구간은 13:21:17 ~ 13:31:17 이다. 시작 때 EBS 대역폭 잔고가 61.0% 로 F0(99.0%)보다 낮았고, k6 가 반복 82번을 보내지 못했다([`run.out`](captures/fault-F3/run.out)) |
| 강제 종료 | API 서버 `i-0a8f415ca1095b870`(대시보드의 b870)의 자바를 13:24:16 에 `kill -9` 했다. 20초 뒤인 13:24:36 에 재시작 정책이 다시 띄운 것을 확인했다([`fault.txt`](captures/fault-F3/fault.txt)). `run` 은 재시작 때문에 회차를 무효로 판정했다. 예상된 무효다 |
| 판정 | 회차 뒤 유효 노출 351,435건과 판정 351,435건이 같다. 밀린 것과 포기한 것은 0건이다([`fault.txt`](captures/fault-F3/fault.txt)) |
| 노출 유실 | **기준(1% 미만)을 넘었다.** 유지 구간에 대기열이 차서 버린 노출이 약 19,260건이고 저장하다 잃은 노출은 0건이다(`run.out` 의 `impression_dropped_inc`, `impression_write_lost_inc`). 유지 구간에 k6 가 202 를 받은 노출 295,102건에 대면 6.5% 다(셈한 값). 이 카운터는 죽은 서버의 메모리에 있던 노출을 세지 못한다. 지표 수집이 2칸 빠진 회차다 |
| 요청 실패 | 유지 구간에 피드 245건(0.81%), 노출 1,628건(0.54%)이 실패했다([`run.out`](captures/fault-F3/run.out) 의 k6 요약). 상태 코드별 수(`k6-status.txt`)가 없어 몇 번이 502 인지는 회차 폴더로 확인하지 못했다. 서버가 잰 5xx 비율은 0% 다([API 대시보드](captures/fault-F3/dashboards/2._서비스/2._API.png)) |

재시작 정책이 다시 띄웠고 판정은 정확했다. 하지만 다시 뜬 b870 의 노출 저장 대기열부터 가득 차 노출을 버렸고, 설계가 말한 몫(죽은 서버의 대기열)보다 훨씬 많이 잃었다(4장). 이 회차는 장애를 일으키기 전부터 릴레이와 DB 가 느려져, 버린 몫 가운데 장애가 낸 것과 환경이 낸 것을 가르지 못했다.

## 2. 시간 흐름

| 시각 | 일 | 근거 |
|---|---|---|
| 13:16:15 | k6 가 부하를 걸었다. 유지 구간은 13:21:17 부터다 | [`fault.txt`](captures/fault-F3/fault.txt), [`구간.txt`](captures/fault-F3/구간.txt), [`run.out`](captures/fault-F3/run.out) |
| 13:23 무렵 | 장애 앞부터 DB 가 느려지기 시작했다. MySQL 느린 쿼리가 13:23 무렵부터 늘고, 릴레이의 미발행 건수가 조금 오르고 13:23 무렵 발행 건수가 한 번 꺾였다 | [RDB](captures/fault-F3/dashboards/5._의존_시스템/1._RDB.png)의 "느린 쿼리 수", [백그라운드 작업](captures/fault-F3/dashboards/2._서비스/3._백그라운드_작업.png)의 "릴레이별 미발행 건수", "릴레이별 발행 건수" |
| 13:24:16 | b870 의 자바를 `kill -9` 했다 | [`fault.txt`](captures/fault-F3/fault.txt) |
| 13:24:36 | 재시작 정책이 다시 띄운 것을 확인했다(재시작 1번) | [`fault.txt`](captures/fault-F3/fault.txt) |
| 13:24 ~ 13:25 무렵 | k6 의 요청 실패율이 6% 남짓까지 올랐다가 13:25 무렵 0 으로 돌아왔다. 남은 두 대의 스레드 수가 늘고 DB 커넥션을 얻는 데 평균 1.75초까지 걸렸다 | [부하 시험](captures/fault-F3/dashboards/7._테스트/부하_시험.png)의 "k6 요청 실패율", [애플리케이션 서버 자원](captures/fault-F3/dashboards/4._런타임/애플리케이션_서버_자원.png)의 "서버별 스레드 수", "DB 커넥션을 얻기까지 걸린 시간" |
| 13:25 무렵 | serve 기록 읽기와 쓰기 실패가 분당 130건 남짓 났고 Valkey 에 새 연결이 몰렸다 | [광고 서빙](captures/fault-F3/dashboards/3._도메인/1._광고_서빙.png)의 "serve 기록 읽기, 쓰기 실패", [인메모리 DB](captures/fault-F3/dashboards/5._의존_시스템/2._인메모리_DB.png)의 "Valkey 에 새로 맺은 연결 수" |
| 13:26 ~ 13:27 무렵 | 다시 뜬 b870 의 톰캣 스레드가 200 개 모두 차고 스레드를 기다린 요청이 50건 남짓 쌓였다. b870 의 JVM CPU 가 95% 남짓이었다. 서버가 잰 피드 p99 가 6.4초까지 올랐다가 13:27 무렵 돌아왔다 | [애플리케이션 서버 자원](captures/fault-F3/dashboards/4._런타임/애플리케이션_서버_자원.png)의 "톰캣 스레드 수", "톰캣 스레드를 기다리는 요청 수", "JVM 의 CPU 사용률", [API](captures/fault-F3/dashboards/2._서비스/2._API.png)의 "엔드포인트별 처리 시간 p99" |
| 13:25 ~ 13:31 무렵 | 릴레이의 발행이 초당 500건 남짓에서 13:27 무렵 100건 남짓으로 줄고 그 뒤 더 줄었다. 미발행 건수가 13:31 무렵 10만 건을 넘었다. 노출 저장 워커가 기다린 시간이 13:31 무렵 2분까지 늘었다 | [백그라운드 작업](captures/fault-F3/dashboards/2._서비스/3._백그라운드_작업.png)의 "릴레이별 발행 건수", "릴레이별 미발행 건수", "워커별 작업 대기 시간" |
| 13:27 무렵 | b870 이 대기열이 차서 노출을 버리기 시작했다 | [광고 서빙](captures/fault-F3/dashboards/3._도메인/1._광고_서빙.png)의 "저장하지 못한 노출 수" |
| 13:29 무렵 | b870 의 노출 저장 대기열이 가득 찼다 | [백그라운드 작업](captures/fault-F3/dashboards/2._서비스/3._백그라운드_작업.png)의 "워커별 대기열 사용률" |
| 13:30 무렵 | 6f4b 도 대기열이 차서 버리기 시작했고 6f4b 의 대기열이 가득 찼다. 1e9e 는 13:31 무렵 80% 남짓이었다 | 같은 두 패널 |
| 13:31:17 | 유지 구간이 끝났다 | [`구간.txt`](captures/fault-F3/구간.txt) |
| 13:36:19 | `run` 이 3(무효)으로 끝났다 | [`fault.txt`](captures/fault-F3/fault.txt) |
| 13:36:33 | 노출과 판정을 맞대 봤다. 유효 351,435건, 판정 351,435건, 밀린 것 0건이다 | [`fault.txt`](captures/fault-F3/fault.txt) |

밀린 노출의 최댓값은 두 값으로 적혀 있다. 유지 구간의 `impression_dispatch_backlog_max` 는 203,931건이다([`run.out`](captures/fault-F3/run.out)). "릴레이별 미발행 건수" 패널은 유지 구간 끝에서 10만 건 남짓이다. 어느 쪽이 맞는지 회차 폴더로 가르지 못했다.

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

트레이스는 이렇게 덮는다([`traces.txt`](captures/fault-F3/traces.txt)).

- 피드 01 ~ 03 은 13:24:39 ~ 13:24:54 로 장애 중이다. 1.42 ~ 1.85초 걸렸고 하위 스팬(회원 조회, 커밋)은 모두 20ms 아래다. 나머지 시간은 스팬이 없는 자리에서 썼다.
- 노출 저장 07 은 13:24:45(장애 중), 08 은 13:28:38(장애 뒤), 09 는 13:24:13(죽이기 3초 전)이다. 모두 `INSERT lunchcatch.impression_log` 가 3.06 ~ 3.46초로 가장 길다.
- 릴레이 04 ~ 06 은 13:20:01 ~ 13:21:09 로 장애 앞이다. 가장 긴 스팬은 `INSERT lunchcatch.deduction_result`(342 ~ 437ms)나 `UPDATE lunchcatch.impression_log`(656ms)다.
- 서빙 로그 저장 10 ~ 12 는 13:17:00 ~ 13:20:30 으로 장애 앞이다.
- 릴레이와 서빙 로그 저장은 장애 중과 장애 뒤의 트레이스가 없다. 릴레이가 느려진 13:25 뒤를 트레이스로 보지 못했다.
- 07 ~ 12 는 로그가 0 줄이다.

## 3. 판정

| 볼 것 | 기준 | 결과 | 판정 |
|---|---|---|---|
| 회복까지 걸린 시간 | 피드와 노출의 5xx 가 장애 앞 수준으로 돌아온다 | k6 의 요청 실패율이 13:24 무렵 올라 13:25 무렵 0 으로 돌아왔다. 죽인 때부터 약 1분이다([부하 시험](captures/fault-F3/dashboards/7._테스트/부하_시험.png)) | 통과 |
| 노출 유실 | 장애가 든 유지 구간 전체에서 1% 미만 | 유지 구간에 버린 노출 약 19,260건, 저장하다 잃은 노출 0건, 202 를 받은 노출 295,102건의 6.5%(셈한 값). 죽은 서버의 메모리에 있던 몫은 들지 않았다 | **실패** |
| 판정이 빠진 유효 노출 | 릴레이가 밀린 노출을 다 넘긴 뒤 0건 | 유효 351,435건 = 판정 351,435건, 밀린 것 0건([`fault.txt`](captures/fault-F3/fault.txt)) | 통과 |
| 판정이 둘인 유효 노출 | 0건. `serve_id` 유일 키가 막는다 | 판정 `BILLED` 351,435건이 유효 노출 수와 같다([`fault.txt`](captures/fault-F3/fault.txt)) | 통과 |

## 4. 설계와 다른 점

**죽은 서버의 몫보다 훨씬 많이 잃었다.** 장애 처리 설계는 그 서버의 대기열에 있던 노출만 잃는다고 적었다.

- 유지 구간에 대기열이 차서 버린 노출이 약 19,260건이다([`run.out`](captures/fault-F3/run.out) 의 `impression_dropped_inc`). 지표 수집이 2칸 빠진 회차다.
- 버린 서버는 다시 뜬 b870 이 먼저고(13:27 무렵) 6f4b 가 뒤다(13:30 무렵). 1e9e 는 버리지 않았다([광고 서빙](captures/fault-F3/dashboards/3._도메인/1._광고_서빙.png)의 "저장하지 못한 노출 수"). 다른 서버가 받아 내다 버린 것이 아니라 다시 뜬 서버가 먼저 버렸다.
- 다시 뜬 b870 은 13:26 ~ 13:27 무렵 톰캣 스레드가 다 차고 CPU 가 95% 남짓이었다. 노출 저장 트레이스는 `INSERT lunchcatch.impression_log` 한 번에 3초 남짓 걸렸다([`traces/08-background-impression-writer`](captures/fault-F3/traces/08-background-impression-writer/)).
- 회차 전체로 세면 k6 가 202 를 받은 노출 373,842건 가운데 351,513건(유효 351,435, 무효 78)이 저장돼 22,329건(6.0%)이 비었다([`run.out`](captures/fault-F3/run.out), [`fault.txt`](captures/fault-F3/fault.txt), 셈한 값). 이 수는 회차 전체이고 위 19,260건은 유지 구간이라 두 수를 빼서 죽은 서버의 몫을 내지 않는다.

**장애가 낸 것인지 이 환경의 한계인지 가르지 못했다.**

- F0 도 유지 구간 후반에 릴레이가 초당 200건 남짓으로 느려지고 노출 저장 워커가 25초까지 기다렸다. 하지만 노출은 버리지 않았고 대기열 최대는 8,752(3대 합)였다([6장](adserving_장애_주입_시험.md#6-기준-회차-결과)). F3 은 대기열 최대가 28,138(3대 합, 상한 30,000 의 94%)이고 워커가 2분까지 기다렸다([`run.out`](captures/fault-F3/run.out)). 지표 수집이 2칸 빠진 회차의 값이다.
- F3 은 EBS 잔고 61.0% 로 시작했고 F0 은 99.0% 로 시작했다. 그리고 F3 은 장애 앞인 13:23 무렵부터 느린 쿼리가 늘고 릴레이가 꺾였다([RDB](captures/fault-F3/dashboards/5._의존_시스템/1._RDB.png)). 회차 중 잔고는 13:20 55%, 13:25 42%, 13:30 27%, 13:35 17% 로 F0(16:45 에 65%)보다 많이 줄었지만 0 에 닿지 않아 디스크 대역폭이 줄지는 않았다([`rds-ebs.txt`](captures/fault-F3/rds-ebs.txt), [F0 `rds-ebs.txt`](captures/fault-F0/rds-ebs.txt)). 그래서 디스크 잔고가 바닥나 느려진 것은 아니다. 장애 앞부터 느려진 까닭을 가르지 못해, 릴레이와 노출 저장이 느려진 몫 가운데 장애가 낸 것은 여전히 가르지 못했다.

**Valkey 를 읽지 못한 피드가 있었다.** Valkey 는 멈추지 않았는데 `ADSERVING_FEED_SERVE_RECORD_READ_FAILED` 가 78건 났고 같은 수의 노출이 무효로 저장됐다([`run.out`](captures/fault-F3/run.out), [`fault.txt`](captures/fault-F3/fault.txt)). serve 기록 실패는 13:25 무렵에 몰렸고 그때 Valkey 에 새 연결이 몰렸다([광고 서빙](captures/fault-F3/dashboards/3._도메인/1._광고_서빙.png), [인메모리 DB](captures/fault-F3/dashboards/5._의존_시스템/2._인메모리_DB.png)). 다시 뜬 서버가 Valkey 연결을 맺는 동안의 실패로 짐작한다. 어느 서버의 실패인지는 회차 폴더로 확인하지 못했다. Valkey 엔진 CPU 는 12% 아래였다([`run.out`](captures/fault-F3/run.out) 의 `valkey_*`).

**죽은 서버로 간 요청이 실패했다.** 13:24 ~ 13:25 무렵 피드 245건, 노출 1,628건이 실패했다. 실패한 요청의 응답 시간 p99 가 피드 10.2ms, 노출 2.11ms 로 짧다([`run.out`](captures/fault-F3/run.out)). 강제 종료에서는 피할 수 없는 몫이다. 상태 코드는 CloudWatch 패널에만 있어 근거로 쓰지 않았다.

**서빙 로그 70건이 비었다.** 회차 전체에서 k6 가 200 을 받은 피드 37,547건은 카드 375,470장이고(피드당 10장, 셈한 값), `serve_log` 는 375,400건이다([`fault.txt`](captures/fault-F3/fault.txt)). 유지 구간의 `serve_log_failed_inc`, `serve_log_dropped_inc` 는 0 이다. 죽은 서버의 대기열에 있던 몫으로 짐작하지만 확인하지 못했다. 판정 기준에는 없는 항목이다.

### 1차 회차(회차 조건이 설계와 달랐다)

같은 날 09:35 에 돈 1차 회차는 결과로 쓰지 않는다. 캡처는 [`captures/fault-F3-1차/`](captures/fault-F3-1차/)에 있다. 시작 때 EBS 대역폭 잔고가 31.0% 였다([`run.out`](captures/fault-F3-1차/run.out)).

- 호스트에서 자바에 `kill -9` 를 보내는 것이 막혀(Permission denied) `docker kill -s KILL` 로 죽였다([그때의 `fault.sh`](https://github.com/lunch-catch/lc-backend/commit/c9b70ebe3d18c98d673c1b98ad4e2b69afebeca0)). Docker 는 이것을 사람이 멈춘 것으로 보아 재시작 정책으로 다시 띄우지 않았고, 약 1분 뒤 손으로 띄웠다([`fault.txt`](captures/fault-F3-1차/fault.txt) 의 09:43:26 강제 종료, 09:44:32 손으로 띄움). 막힌 까닭은 SSM 에이전트가 AppArmor 에 묶여 `docker-default` 로 묶인 컨테이너에 신호를 보내지 못한 것이다. `systemd-run` 을 거쳐 보내게 고쳤다([고친 커밋](https://github.com/lunch-catch/lc-backend/commit/56003b1d5bd9d642e80fb81a361d9934613a769e)).
- `fault.sh` 가 헬스체크 교체를 멈춘 뒤 부른 `reset` 이 교체를 다시 켜, 오토스케일링 그룹이 죽인 서버를 09:44:07 에 종료하고 새 서버로 바꿨다. F4 와 같이 고쳤다.
- 그 회차에서 노출 220,271건 중 104,842건(47.6%)과 서빙 로그 19,698건(8.9%)을 잃었다. 피드 500 이 7,664건, 502 가 노출 1,851건, 피드 323건이다. 판정이 빠진 유효 노출은 0건이다(유효 176,245 = 판정 176,245, 손으로 셌다).
- 경고 로그는 `ADSERVING_IMPRESSION_WRITE_FAILED` 130건, `ADSERVING_FEED_SERVE_LOG_WRITE_FAILED` 47건, `ADSERVING_FEED_VISIT_WRITE_FAILED` 44건, `ADSERVING_CANDIDATE_CACHE_RELOAD_FAILED` 9건, `ADSERVING_IMPRESSION_BACKLOG_COUNT_FAILED` 8건, `ADSERVING_IMPRESSION_DISPATCH_FAILED` 8건, 지표 수집 실패 74칸이다.
- 그 회차가 끝날 무렵인 09:55 에 RDS 가 스스로 페일오버했다("The RDS Multi-AZ primary instance is busy and unresponsive", [`rds-events.txt`](captures/fault-F3-1차/rds-events.txt)).

### 자료끼리 어긋난 것

- 밀린 노출의 최댓값: `run.out` 203,931건, "릴레이별 미발행 건수" 패널 10만 건 남짓이다. F0 은 `run.out` 69,863건, 패널 6만 건 남짓으로 가깝다.
- 재시작: [`fault.txt`](captures/fault-F3/fault.txt) 는 재시작 1번이고 [호스트](captures/fault-F3/dashboards/6._인프라/1._호스트.png)의 "컨테이너별 재시작 횟수"는 0 이다.
- 지표 수집 실패: `run.out` 은 2칸이고 모니터링 패널은 b870 에서 5번이다.
- [시스템 개요](captures/fault-F3/dashboards/1._개요/시스템_개요.png)의 노출 유실률은 42.60% 다. 구간 끝의 값으로 보이며 위의 6.5% 와 구간이 다르다.

### 보지 못한 자료

- `loss.txt`, `loss-spec.txt` 가 없다. 유지 구간에 서버가 202 를 낸 수(`http_server_requests` 202)를 받지 못해 분모를 k6 의 수로 갈음했다.
- `k6-status.txt` 가 없어 실패한 요청의 상태 코드를 세지 못했다.
- RDS 의 회차 중 상태는 `run.out` 의 `rds_CPUUtilization`(38 ~ 46%)과 `rds_CPUCreditBalance`(0.0)만 있다. 디스크 지연과 IOPS 는 없다.
- SLI 대시보드, API 대시보드의 ALB 패널, RDB 대시보드의 RDS CPU, 여유 메모리, 저장 공간 패널은 CloudWatch 를 옮긴 것이라 근거로 쓰지 않았다.
- 릴레이와 서빙 로그 저장의 트레이스가 장애 중과 장애 뒤를 덮지 못한다. 07 ~ 12 의 트레이스는 로그가 0 줄이다.
- 다른 시나리오의 결과 문서(F4 등)는 열지 않았다.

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
