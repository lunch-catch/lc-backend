/*
 * campaign_daily_report  |  패스 수 pass_count 추가 (#1499)
 * 점주 캠페인 퍼널이 event_log 대신 이 표에서 노출, 찜, 패스, 발급, 사용을 읽는다. 다른 넷은 이미 있고 패스만 없다.
 * 일별 집계의 CampaignReportStep 이 찜처럼 event_log 의 pass 를 캠페인과 영업일로 세어 채운다.
 */
ALTER TABLE campaign_daily_report
    ADD COLUMN pass_count BIGINT NOT NULL DEFAULT 0 COMMENT '패스 수' AFTER wish_count,
    ALGORITHM = INSTANT;

/*
 * 이미 있는 행은 위에서 0 이 된다. 그대로 두면 지난 기간의 패스율이 0 으로 나와 event_log 에 남은 pass 로 채운다.
 * 행마다 값이 달라 기본값으로 채우지 못해 UPDATE 를 쓴다. 두 표 모두 13개월 보존이라 남은 행은 원천이 함께 남아 있다.
 * occurred_at 은 한국 시각이라 그 날짜가 영업일이다. 리포트 행이 없는 날의 pass 는 채울 자리가 없어 남긴다.
 */
UPDATE campaign_daily_report r
    JOIN (SELECT campaign_id, DATE(occurred_at) AS business_date, COUNT(*) AS pass_count
            FROM event_log
           WHERE event_type = 'pass' AND campaign_id IS NOT NULL
           GROUP BY campaign_id, DATE(occurred_at)) p
      ON p.campaign_id = r.campaign_id AND p.business_date = r.business_date
   SET r.pass_count = p.pass_count;
