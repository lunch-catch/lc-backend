package com.lunchcatch.analytics.query.repository;

import com.lunchcatch.analytics.query.CampaignFunnelTotal;
import com.lunchcatch.analytics.query.CampaignReportTotal;
import java.sql.Date;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class CampaignReportQueryRepository {

    private static final String SUM_FUNNEL = """
            SELECT COUNT(CASE WHEN owner_id IS NOT NULL AND owner_id <> ? THEN 1 END) AS other_owner_rows,
                   COALESCE(SUM(CASE WHEN owner_id = ? THEN valid_impression_count END), 0) AS impression_count,
                   COALESCE(SUM(CASE WHEN owner_id = ? THEN wish_count END), 0) AS wish_count,
                   COALESCE(SUM(CASE WHEN owner_id = ? THEN pass_count END), 0) AS pass_count,
                   COALESCE(SUM(CASE WHEN owner_id = ? THEN issued_count END), 0) AS issued_count,
                   COALESCE(SUM(CASE WHEN owner_id = ? THEN redeem_count END), 0) AS redeem_count
            FROM campaign_daily_report
            WHERE campaign_id = ? AND business_date BETWEEN ? AND ? AND report_status = 'FINALIZED'
            """;

    private final JdbcTemplate jdbc;

    public CampaignReportQueryRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /*
     * 캠페인마다 기간의 소진액과 유효 노출을 합한다. 기간이 null 이면 그 캠페인의 모든 행을 합한다.
     * 행이 없는 캠페인은 결과에 없다. 0 으로 채우는 일은 서비스가 한다.
     * 확정된 행만 합한다. 집계 중(AGGREGATING) 행은 확정 전 값이라 소진액에 넣지 않는다(#895).
     */
    public List<CampaignReportTotal> sumByCampaign(List<Long> campaignIds, LocalDate from, LocalDate to) {
        String placeholders = String.join(", ", Collections.nCopies(campaignIds.size(), "?"));
        StringBuilder sql = new StringBuilder("""
                SELECT campaign_id, SUM(spent_amount) AS spent_amount,
                       SUM(valid_impression_count) AS valid_impression_count
                FROM campaign_daily_report
                WHERE campaign_id IN (""").append(placeholders).append(") AND report_status = 'FINALIZED'");
        List<Object> args = new ArrayList<>(campaignIds);
        if (from != null) {
            sql.append(" AND business_date BETWEEN ? AND ?");
            args.add(Date.valueOf(from));
            args.add(Date.valueOf(to));
        }
        sql.append(" GROUP BY campaign_id");
        return jdbc.query(sql.toString(),
                (rs, index) -> new CampaignReportTotal(rs.getLong("campaign_id"), rs.getLong("spent_amount"),
                        rs.getLong("valid_impression_count")),
                args.toArray());
    }

    /*
     * 한 캠페인의 기간 확정 행에서 퍼널 다섯 숫자를 합한다(#1499). 그 점주의 행만 합하고 다른 점주의 행은 수만 센다.
     * owner_id 가 비어 있는 V2 이전 행은 어느 점주의 것도 아니어서 합하지도 세지도 않는다. 점주 일별 리포트와 같다.
     */
    public CampaignFunnelTotal sumFunnel(long campaignId, long ownerId, LocalDate from, LocalDate to) {
        return jdbc.queryForObject(SUM_FUNNEL,
                (rs, index) -> new CampaignFunnelTotal(rs.getLong("other_owner_rows") > 0,
                        rs.getLong("impression_count"), rs.getLong("wish_count"), rs.getLong("pass_count"),
                        rs.getLong("issued_count"), rs.getLong("redeem_count")),
                ownerId, ownerId, ownerId, ownerId, ownerId, ownerId, campaignId, Date.valueOf(from), Date.valueOf(to));
    }
}
