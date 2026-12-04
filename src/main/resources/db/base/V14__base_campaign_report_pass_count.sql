/*
 * 기본 세계의 캠페인 리포트 행에 패스 수를 채운다 (#1499).
 * 분석 마이그레이션 V9 가 같은 일을 하지만 빈 DB 에서는 도메인 마이그레이션이 먼저 돌아 V7 이 넣은 행을 보지 못한다.
 * 이미 적용된 V7 은 체크섬 때문에 고치지 않는다. 그래서 그보다 뒤인 이 파일에서 채운다.
 */

UPDATE campaign_daily_report r
    JOIN (SELECT campaign_id, DATE(occurred_at) AS business_date, COUNT(*) AS pass_count
            FROM event_log
           WHERE event_type = 'pass' AND campaign_id BETWEEN 10000001 AND 19999999
           GROUP BY campaign_id, DATE(occurred_at)) p
      ON p.campaign_id = r.campaign_id AND p.business_date = r.business_date
   SET r.pass_count = p.pass_count;
