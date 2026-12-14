-- 00:00 묶음 캠페인 네 단계의 회차 결과를 읽는다(#1592). run.sh 가 앞에 SET @d = 영업일; 을 붙여 부른다.
--
-- 단계마다 batch_execution_log 에 자기 행이 있다. 시간은 finished_at - created_at 이다.
-- created_at 은 단계를 시작할 때 행을 만든 시각이고 finished_at 은 닫은 시각이다.
-- 묶음 행(DAILY_0000)의 시간은 쓰지 않는다. 재실행 API 가 그 행의 created_at 을 덮고 이어받기 대기가 섞인다.
--
-- 열: 작업, 상태, 실행 세대, 자동 재실행 횟수, 처리 건수, 걸린 밀리초, 시작, 끝, 실패 사유. 탭으로 나뉜다.
-- 행은 단계의 순서대로 나온다.
-- 묶음 단계는 건수를 돌려주지 않아 processed_count 가 비어 있다(DailyJob.run 이 void 다). 그래서 처리 건수 열은 쓰지 않는다.
SELECT job_name,
       status,
       attempt_no,
       retry_count,
       IFNULL(processed_count, -1) AS processed_count,
       IFNULL(TIMESTAMPDIFF(MICROSECOND, created_at, finished_at) DIV 1000, -1) AS duration_ms,
       created_at,
       IFNULL(finished_at, 'NULL') AS finished_at,
       IFNULL(REPLACE(failure_reason, CHAR(9), ' '), '-') AS failure_reason
FROM batch_execution_log
WHERE business_date = @d
  AND job_name IN ('CAMPAIGN_END_EXPIRED', 'CAMPAIGN_START_SCHEDULED', 'CAMPAIGN_STORE_SUMMARY',
                   'CAMPAIGN_APPLY_PENDING_BUDGET')
ORDER BY FIELD(job_name, 'CAMPAIGN_END_EXPIRED', 'CAMPAIGN_START_SCHEDULED', 'CAMPAIGN_STORE_SUMMARY',
               'CAMPAIGN_APPLY_PENDING_BUDGET');

-- 단계가 바꾼 행을 시험 데이터 대역에서 센다. 처리 건수 대신 쓴다. 열은 확인 이름과 건수다.
-- 가게 요약은 시작 단계가 같은 날 만든 요약 행과 섞이지 않게 시작일이 오늘이 아닌 캠페인만 센다.
SET @lo = 50000001, @hi = 50999999;
SELECT 'CHECK_END', COUNT(*) FROM campaign
WHERE campaign_id BETWEEN @lo AND @hi AND status = 'ENDED' AND end_date < @d
UNION ALL
SELECT 'CHECK_START', COUNT(*) FROM campaign
WHERE campaign_id BETWEEN @lo AND @hi AND status = 'ACTIVE' AND start_date = @d
UNION ALL
SELECT 'CHECK_SUMMARY', COUNT(*) FROM store_campaign_summary s
JOIN campaign c ON c.campaign_id = s.campaign_id
WHERE s.campaign_id BETWEEN @lo AND @hi AND s.business_date = @d AND s.campaign_status = 'ACTIVE' AND c.start_date < @d
UNION ALL
SELECT 'CHECK_BUDGET_LEFT', COUNT(*) FROM campaign
WHERE campaign_id BETWEEN @lo AND @hi AND pending_daily_budget IS NOT NULL;
