package com.lunchcatch.campaign.service;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.lunchcatch.campaign.contract.Cause;
import com.lunchcatch.campaign.contract.FundingJudgement;
import com.lunchcatch.campaign.contract.Judgement;
import java.time.LocalDate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class CampaignFundingUpdaterImplTest {

    private static final LocalDate BUSINESS_DATE = LocalDate.of(2026, 10, 13);

    @Mock
    private CampaignStatusService campaignStatusService;

    private CampaignFundingUpdaterImpl updater;

    @BeforeEach
    void setUp() {
        updater = new CampaignFundingUpdaterImpl(campaignStatusService);
    }

    @Test
    @DisplayName("NO_POINTS 판정은 pauseFromFunding을 부른다")
    void NO_POINTS는_pauseFromFunding을_부른다() {
        FundingJudgement judgement = judgement(Judgement.NO_POINTS, Cause.DAILY);

        updater.applyFundingJudgement(judgement);

        verify(campaignStatusService).pauseFromFunding(eq(1L), eq(BUSINESS_DATE), anyString());
        verify(campaignStatusService, never()).resumeFromFunding(anyLong(), eq(BUSINESS_DATE), anyString());
    }

    @Test
    @DisplayName("RESUME 판정은 resumeFromFunding을 부른다")
    void RESUME은_resumeFromFunding을_부른다() {
        FundingJudgement judgement = judgement(Judgement.RESUME, Cause.RECHARGE);

        updater.applyFundingJudgement(judgement);

        verify(campaignStatusService).resumeFromFunding(eq(1L), eq(BUSINESS_DATE), anyString());
        verify(campaignStatusService, never()).pauseFromFunding(anyLong(), eq(BUSINESS_DATE), anyString());
    }

    @Test
    @DisplayName("OK 판정은 아무 상태도 바꾸지 않는다")
    void OK는_아무것도_바꾸지_않는다() {
        FundingJudgement judgement = judgement(Judgement.OK, Cause.DAILY);

        updater.applyFundingJudgement(judgement);

        verifyNoInteractions(campaignStatusService);
    }

    @ParameterizedTest
    @EnumSource(value = Judgement.class, names = {"NO_POINTS", "RESUME"})
    @DisplayName("00:00 판정에서 가게가 요약을 거부한 캠페인은 건너뛰어 다음 캠페인의 판정이 이어진다")
    void 일일_판정은_요약이_거부된_캠페인을_건너뛴다(Judgement judgement) {
        rejectSummary();

        assertThatCode(() -> updater.applyFundingJudgement(judgement(judgement, Cause.DAILY)))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("충전 재예약에서 가게가 요약을 거부하면 예외를 올려 예약까지 함께 되돌린다")
    void 충전_재예약은_요약이_거부되면_예외를_올린다() {
        rejectSummary();

        assertThatThrownBy(() -> updater.applyFundingJudgement(judgement(Judgement.RESUME, Cause.RECHARGE)))
                .isInstanceOf(StoreSummaryRejectedException.class);
    }

    @Test
    @DisplayName("요약 거부가 아닌 예외는 00:00 판정에서도 올린다")
    void 요약_거부가_아닌_예외는_올린다() {
        doThrow(new IllegalArgumentException("campaign not found: 1"))
                .when(campaignStatusService).pauseFromFunding(anyLong(), any(), anyString());

        assertThatThrownBy(() -> updater.applyFundingJudgement(judgement(Judgement.NO_POINTS, Cause.DAILY)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private void rejectSummary() {
        StoreSummaryRejectedException rejected =
                new StoreSummaryRejectedException(new IllegalArgumentException("할인 대상 메뉴가 해당 가게에 속하지 않습니다."));
        lenient().doThrow(rejected).when(campaignStatusService).pauseFromFunding(anyLong(), any(), anyString());
        lenient().doThrow(rejected).when(campaignStatusService).resumeFromFunding(anyLong(), any(), anyString());
    }

    private FundingJudgement judgement(Judgement judgement, Cause cause) {
        return new FundingJudgement(1L, 10L, BUSINESS_DATE, judgement, cause, 1000L, 100L, 50_000L, 5000L);
    }
}
