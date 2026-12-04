package com.lunchcatch.campaign.service;

import com.lunchcatch.campaign.contract.CampaignFundingUpdater;
import com.lunchcatch.campaign.contract.Cause;
import com.lunchcatch.campaign.contract.FundingJudgement;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/*
 * 정산의 FundingJudgement를 캠페인 상태 전이로 옮긴다. 금액과 판정 계기는 캠페인이 보관하지
 * 않고 CampaignStatusLog.reason에 감사용으로만 남긴다.
 *
 * 가게가 요약을 거부한 캠페인(할인 대상 메뉴가 그 가게 메뉴가 아님)은 00:00 판정에서 건너뛴다(#1524). 종료, 시작, 가게
 * 요약 단계와 같은 규칙이다. 예외를 올리면 판정 단계가 실패해 그날 모든 점주의 광고가 나가지 않는다. 건너뛴 캠페인은
 * 판정 전 상태로 남고, 후보 적재도 같은 조건으로 빼서 광고가 나가지 않는다.
 *
 * 충전 재예약은 예외를 그대로 올린다. 호출자의 트랜잭션 안이라 여기서 삼켜도 커밋되지 않는다. 예약까지 함께
 * 되돌아가 포인트가 잔액에 남고, 재예약 워커가 그날 안에 다시 시도한다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CampaignFundingUpdaterImpl implements CampaignFundingUpdater {

    private final CampaignStatusService campaignStatusService;

    @Override
    public void applyFundingJudgement(FundingJudgement judgement) {
        try {
            apply(judgement);
        } catch (StoreSummaryRejectedException e) {
            if (judgement.cause() != Cause.DAILY) {
                throw e;
            }
            log.error("event=CAMPAIGN_FUNDING_JUDGEMENT_SKIPPED reason=DATA_ERROR campaignId={} businessDate={} judgement={} detail={}",
                    judgement.campaignId(), judgement.businessDate(), judgement.judgement(), e.getMessage(), e);
        }
    }

    private void apply(FundingJudgement judgement) {
        String note = judgementNote(judgement);
        switch (judgement.judgement()) {
            case NO_POINTS -> campaignStatusService.pauseFromFunding(
                    judgement.campaignId(), judgement.businessDate(), note);
            case RESUME -> campaignStatusService.resumeFromFunding(
                    judgement.campaignId(), judgement.businessDate(), note);
            case OK -> { }
        }
    }

    private String judgementNote(FundingJudgement judgement) {
        return "cause=%s reservedAmount=%d unitPrice=%d configuredDailyBudget=%d todaySpend=%d".formatted(
                judgement.cause(), judgement.reservedAmount(), judgement.unitPrice(),
                judgement.configuredDailyBudget(), judgement.todaySpend());
    }
}
