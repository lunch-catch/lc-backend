# Valkey 다운 장애 주입 시험 결과

[장애 주입 시험](adserving_장애_주입_시험.md)의 F2 결과를 적는다. 조건과 판정 기준은 그 문서가 갖는다.

## 1. 요약

시험 뒤 적는다.

## 2. 시간 흐름

장애를 일으킨 때, 되돌린 때, 회복한 때를 회차의 `fault.txt` 와 대시보드에서 옮긴다.

## 3. 판정

| 볼 것 | 기준 | 결과 | 판정 |
|---|---|---|---|

## 4. 설계와 다른 점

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
