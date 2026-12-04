package com.lunchcatch.analytics.query.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.lunchcatch.analytics.DailyAggregation;
import com.lunchcatch.analytics.exception.AnalyticsErrorCode;
import com.lunchcatch.analytics.exception.AnalyticsException;
import com.lunchcatch.analytics.query.CampaignFunnelTotal;
import com.lunchcatch.analytics.query.dto.CampaignFunnelResponse;
import com.lunchcatch.analytics.query.repository.CampaignReportQueryRepository;
import com.lunchcatch.ops.contract.BatchExecutionQueryService;
import java.time.LocalDate;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.security.access.AccessDeniedException;

class CampaignFunnelQueryServiceTest {

    private static final long OWNER_ID = 7L;
    private static final long CAMPAIGN_ID = 11L;
    private static final LocalDate FROM = LocalDate.of(2026, 10, 1);
    private static final LocalDate TO = LocalDate.of(2026, 10, 7);

    private final CampaignReportQueryRepository repository = mock(CampaignReportQueryRepository.class);
    private final BatchExecutionQueryService batchExecutions = mock(BatchExecutionQueryService.class);
    private CampaignFunnelQueryService service;

    @BeforeEach
    void setUp() {
        service = new CampaignFunnelQueryService(repository, batchExecutions);
    }

    @Test
    void 확정된_리포트의_합으로_비율을_계산한다() {
        aggregatedThrough(FROM, TO, TO);
        when(repository.sumFunnel(CAMPAIGN_ID, OWNER_ID, FROM, TO))
                .thenReturn(new CampaignFunnelTotal(false, 1000, 200, 600, 100, 60));

        CampaignFunnelResponse result = service.query(OWNER_ID, CAMPAIGN_ID, FROM, TO);

        assertThat(result.campaignId()).isEqualTo(CAMPAIGN_ID);
        assertThat(result.from()).isEqualTo(FROM);
        assertThat(result.to()).isEqualTo(TO);
        assertThat(result.impressionCount()).isEqualTo(1000);
        assertThat(result.wishCount()).isEqualTo(200);
        assertThat(result.passCount()).isEqualTo(600);
        assertThat(result.issuedCount()).isEqualTo(100);
        assertThat(result.redeemCount()).isEqualTo(60);
        assertThat(result.wishRate()).isEqualByComparingTo("0.2");
        assertThat(result.passRate()).isEqualByComparingTo("0.6");
        assertThat(result.wishToIssueRate()).isEqualByComparingTo("0.5");
        assertThat(result.issueToRedeemRate()).isEqualByComparingTo("0.6");
    }

    @Test
    void 종료일은_일별_집계가_성공한_마지막_영업일로_자르고_그_범위를_돌려준다() {
        LocalDate lastAggregated = TO.minusDays(2);
        aggregatedThrough(FROM, TO, lastAggregated);
        when(repository.sumFunnel(CAMPAIGN_ID, OWNER_ID, FROM, lastAggregated))
                .thenReturn(new CampaignFunnelTotal(false, 10, 0, 0, 0, 0));

        CampaignFunnelResponse result = service.query(OWNER_ID, CAMPAIGN_ID, FROM, TO);

        assertThat(result.from()).isEqualTo(FROM);
        assertThat(result.to()).isEqualTo(lastAggregated);
        assertThat(result.impressionCount()).isEqualTo(10);
    }

    @Test
    void 기간_안에_집계가_성공한_영업일이_없으면_기간_오류다() {
        when(batchExecutions.findSucceededBusinessDates(DailyAggregation.JOB_NAME, FROM, TO.plusDays(1)))
                .thenReturn(List.of());

        assertThatThrownBy(() -> service.query(OWNER_ID, CAMPAIGN_ID, FROM, TO))
                .isInstanceOfSatisfying(AnalyticsException.class,
                        exception -> assertThat(exception.getErrorCode()).isEqualTo(AnalyticsErrorCode.INVALID_PERIOD));
        verifyNoInteractions(repository);
    }

    @Test
    void 기록이_없으면_건수는_0이고_비율은_null이다() {
        aggregatedThrough(FROM, TO, TO);
        when(repository.sumFunnel(CAMPAIGN_ID, OWNER_ID, FROM, TO))
                .thenReturn(new CampaignFunnelTotal(false, 0, 0, 0, 0, 0));

        CampaignFunnelResponse result = service.query(OWNER_ID, CAMPAIGN_ID, FROM, TO);

        assertThat(result.impressionCount()).isZero();
        assertThat(result.wishRate()).isNull();
        assertThat(result.passRate()).isNull();
        assertThat(result.wishToIssueRate()).isNull();
        assertThat(result.issueToRedeemRate()).isNull();
    }

    @Test
    void 소수점_여섯_자리로_반올림하고_100퍼센트를_넘는_비율도_보존한다() {
        aggregatedThrough(FROM, TO, TO);
        when(repository.sumFunnel(CAMPAIGN_ID, OWNER_ID, FROM, TO))
                .thenReturn(new CampaignFunnelTotal(false, 3, 1, 2, 2, 3));

        CampaignFunnelResponse result = service.query(OWNER_ID, CAMPAIGN_ID, FROM, TO);

        assertThat(result.wishRate()).isEqualByComparingTo("0.333333");
        assertThat(result.passRate()).isEqualByComparingTo("0.666667");
        assertThat(result.wishToIssueRate()).isEqualByComparingTo("2");
        assertThat(result.issueToRedeemRate()).isEqualByComparingTo("1.5");
    }

    @Test
    void 분모가_있고_분자가_없으면_비율은_0이다() {
        aggregatedThrough(FROM, TO, TO);
        when(repository.sumFunnel(CAMPAIGN_ID, OWNER_ID, FROM, TO))
                .thenReturn(new CampaignFunnelTotal(false, 10, 0, 0, 0, 0));

        CampaignFunnelResponse result = service.query(OWNER_ID, CAMPAIGN_ID, FROM, TO);

        assertThat(result.wishRate()).isZero();
        assertThat(result.passRate()).isZero();
        assertThat(result.wishToIssueRate()).isNull();
        assertThat(result.issueToRedeemRate()).isNull();
    }

    @Test
    void 양끝을_포함해_31일까지_조회한다() {
        LocalDate lastDay = FROM.plusDays(30);
        aggregatedThrough(FROM, lastDay, lastDay);
        when(repository.sumFunnel(CAMPAIGN_ID, OWNER_ID, FROM, lastDay))
                .thenReturn(new CampaignFunnelTotal(false, 0, 0, 0, 0, 0));

        assertThat(service.query(OWNER_ID, CAMPAIGN_ID, FROM, lastDay).to()).isEqualTo(lastDay);
    }

    @ParameterizedTest
    @MethodSource("invalidPeriods")
    void 잘못된_기간은_거절한다(LocalDate from, LocalDate to) {
        assertThatThrownBy(() -> service.query(OWNER_ID, CAMPAIGN_ID, from, to))
                .isInstanceOfSatisfying(AnalyticsException.class,
                        exception -> assertThat(exception.getErrorCode()).isEqualTo(AnalyticsErrorCode.INVALID_PERIOD));
    }

    static Stream<Arguments> invalidPeriods() {
        return Stream.of(Arguments.of(null, TO), Arguments.of(FROM, null),
                Arguments.of(TO, FROM), Arguments.of(FROM, FROM.plusDays(31)));
    }

    @Test
    void 기간에_다른_점주의_리포트_행이_있으면_거절한다() {
        aggregatedThrough(FROM, TO, TO);
        when(repository.sumFunnel(CAMPAIGN_ID, OWNER_ID, FROM, TO))
                .thenReturn(new CampaignFunnelTotal(true, 0, 0, 0, 0, 0));

        assertThatThrownBy(() -> service.query(OWNER_ID, CAMPAIGN_ID, FROM, TO))
                .isInstanceOf(AccessDeniedException.class);
    }

    private void aggregatedThrough(LocalDate from, LocalDate to, LocalDate last) {
        when(batchExecutions.findSucceededBusinessDates(DailyAggregation.JOB_NAME, from, to.plusDays(1)))
                .thenReturn(from.datesUntil(last.plusDays(1)).toList());
    }
}
