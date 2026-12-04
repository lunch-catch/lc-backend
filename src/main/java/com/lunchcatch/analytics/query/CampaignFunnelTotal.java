package com.lunchcatch.analytics.query;

// 캠페인 하나의 기간 퍼널 합이다. ownedByOther 는 기간에 다른 점주의 리포트 행이 있는지다
public record CampaignFunnelTotal(
        boolean ownedByOther,
        long impressionCount,
        long wishCount,
        long passCount,
        long issuedCount,
        long redeemCount
) {
}
