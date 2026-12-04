package com.lunchcatch.analytics.query.service;

import static com.lunchcatch.analytics.DailyAggregation.JOB_NAME;

import com.lunchcatch.analytics.exception.AnalyticsErrorCode;
import com.lunchcatch.analytics.exception.AnalyticsException;
import com.lunchcatch.analytics.query.CampaignFunnelTotal;
import com.lunchcatch.analytics.query.dto.CampaignFunnelResponse;
import com.lunchcatch.analytics.query.repository.CampaignReportQueryRepository;
import com.lunchcatch.ops.contract.BatchExecutionQueryService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

/*
 * 점주 캠페인 퍼널이다. campaign_daily_report 의 확정 행에서 노출, 찜, 패스, 발급, 사용을 합한다(#1499).
 * 다섯 숫자가 같은 영업일까지 세지도록 종료일을 일별 집계가 성공한 마지막 영업일로 자르고 실제로 센 범위를 돌려준다.
 * 소유는 리포트 행의 owner_id 로 확인한다. 기간에 행이 없으면 남의 캠페인이어도 0 을 돌려주어 존재 여부가 새지 않는다.
 */
@Service
public class CampaignFunnelQueryService {

    private static final int MAX_DAYS = 31;

    private final CampaignReportQueryRepository repository;
    private final BatchExecutionQueryService batchExecutions;

    public CampaignFunnelQueryService(CampaignReportQueryRepository repository,
            BatchExecutionQueryService batchExecutions) {
        this.repository = repository;
        this.batchExecutions = batchExecutions;
    }

    public CampaignFunnelResponse query(long ownerId, long campaignId, LocalDate from, LocalDate to) {
        if (from == null || to == null || to.isBefore(from) || ChronoUnit.DAYS.between(from, to) >= MAX_DAYS) {
            throw new AnalyticsException(AnalyticsErrorCode.INVALID_PERIOD);
        }
        LocalDate counted = batchExecutions.findSucceededBusinessDates(JOB_NAME, from, to.plusDays(1)).stream()
                .max(Comparator.naturalOrder())
                .orElseThrow(() -> new AnalyticsException(AnalyticsErrorCode.INVALID_PERIOD));

        CampaignFunnelTotal total = repository.sumFunnel(campaignId, ownerId, from, counted);
        if (total.ownedByOther()) {
            throw new AccessDeniedException("본인 캠페인만 조회할 수 있습니다.");
        }
        return new CampaignFunnelResponse(campaignId, from, counted,
                total.impressionCount(), total.wishCount(), total.passCount(),
                total.issuedCount(), total.redeemCount(),
                rate(total.wishCount(), total.impressionCount()),
                rate(total.passCount(), total.impressionCount()),
                rate(total.issuedCount(), total.wishCount()),
                rate(total.redeemCount(), total.issuedCount()));
    }

    private static BigDecimal rate(long numerator, long denominator) {
        return denominator == 0 ? null : BigDecimal.valueOf(numerator)
                .divide(BigDecimal.valueOf(denominator), 6, RoundingMode.HALF_UP);
    }
}
