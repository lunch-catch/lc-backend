package com.lunchcatch.billing.reconciliation.service;

import com.lunchcatch.billing.deduction.cache.DailySpend;
import com.lunchcatch.billing.deduction.cache.DailySpendCounter;
import com.lunchcatch.billing.deduction.repository.DeductionResultRepository;
import com.lunchcatch.billing.dto.CampaignSpend;
import com.lunchcatch.billing.reconciliation.dto.CampaignCounterMismatch;
import com.lunchcatch.billing.reconciliation.dto.CampaignOverspend;
import com.lunchcatch.billing.repository.PointLedgerRepository;
import com.lunchcatch.billing.reservation.entity.BudgetDailyPlan;
import com.lunchcatch.billing.reservation.repository.BudgetDailyPlanRepository;
import com.lunchcatch.ops.contract.BatchExecutionQueryService;
import com.lunchcatch.ops.contract.BatchExecutionRecord;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/*
 * 당일 소진 카운터와 판정의 BILLED 단가 합을 캠페인마다 견준다(CAMPAIGN_SPEND_VS_LEDGER, 배치 설계 I-05).
 * 판정과 카운터만 본다. 노출 로그는 읽지 않는다. 판정이 소진의 정본이다(#1287). 종류 이름의 LEDGER 는 원장 DEDUCT 와
 * 견주던 때의 이름이고, 관리자 API 의 checkType 으로 나가는 공개 계약이라 그대로 둔다.
 *
 * 대조는 00:00 전일 대조(reconcilePreviousDay) 하나다. 다르면 불일치를 기록만 한다. 그날이 끝나 카운터를 고쳐도
 * 쓰일 곳이 없어서 카운터를 다시 만들지 않고 resolution_type 도 비워 둔다. 서빙이 하루 종일이라 당일 대조는 두지 않는다.
 * 그래서 카운터가 판정보다 큰 차이(알려진 한계 L-1)는 그날 안에 고쳐지지 않는다.
 *
 * 해시가 없는 캠페인은 견줄 값이 없어 건너뛰고 WARN 으로 남긴다. Valkey 재시작이나 만료로 사라진 경우다.
 *
 * 판정 BILLED 단가 합이 그날 예약액(계획의 daily_budget)을 넘었는지도 본다(CAMPAIGN_OVERSPEND). 해시가 판정으로 재구성되면
 * 카운터와 판정이 같아져 위 대조로는 초과 소진(알려진 한계 L-2, L-4)이 보이지 않는다. 판정에 기록된 과금이라 되돌리지 않고
 * 기록만 한다. 이 확인은 카운터가 필요 없어 해시가 없는 캠페인도 한다.
 *
 * 트랜잭션을 걸지 않는다. Valkey 카운터를 읽는 동안 DB 연결과 트랜잭션을 쥐고 있지 않게 하기 위해서다. 계획과 판정 합은
 * 저장소 호출마다 짧은 읽기로 읽고, 불일치 기록만 묶음마다 SpendMismatchRecorder 의 트랜잭션 하나로 쓴다. Valkey 는
 * DB 트랜잭션에 묶이지 않으므로 하나로 묶어도 카운터와 판정을 같은 시점에 읽는 효과는 없다. 차감은 노출을 받은 날로
 * 들어오지만, 자정 직전에 시작한 요청은 00:00 뒤에 커밋될 수 있다. 전일 대사는 평소 해제보다 먼저 돌아 그 차감을 해제 계산에
 * 넣었는지 알 수 없으므로 해제가 끝난 뒤의 등식은 reconcileReleasedDay 가 이틀 뒤에 따로 본다.
 * 대사가 실패했으면 해제 뒤에 다시 돌 수 있다(#1507). 견주는 값은 해제로 바뀌지 않아 결과가 같다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SpendReconciliationService {

    // 한 번에 견주는 캠페인 수다. 카운터 읽기 한 번과 판정 그룹 합 한 번이 이 크기로 나간다
    static final int CHUNK = 500;

    private final BudgetDailyPlanRepository planRepository;
    private final PointLedgerRepository ledgerRepository;
    private final DeductionResultRepository deductionRepository;
    private final SpendMismatchRecorder mismatchRecorder;
    private final DailySpendCounter spendCounter;
    private final BatchExecutionQueryService batchExecutions;
    private final Clock clock;

    /*
     * runDate 의 전날을 대조하고 기록한 불일치 수를 돌려준다.
     * 불일치 행의 job_execution_id 는 이 대조를 돌린 작업 행(jobName, runDate)을 가리킨다.
     * 같은 날을 다시 대조해도 불일치 행은 종류와 캠페인마다 하나다.
     */
    public int reconcilePreviousDay(LocalDate runDate, String jobName) {
        LocalDate target = runDate.minusDays(1);
        Map<Long, Long> reservedByCampaign = new HashMap<>();
        for (BudgetDailyPlan plan : planRepository.findByBusinessDate(target)) {
            reservedByCampaign.put(plan.getCampaignId(), plan.getDailyBudget());
        }
        if (reservedByCampaign.isEmpty()) {
            return 0;
        }
        List<Long> campaignIds = reservedByCampaign.keySet().stream().sorted().toList();
        Long jobExecutionId = findRunId(runDate, jobName);
        LocalDateTime now = LocalDateTime.now(clock);
        int mismatches = 0;
        int missing = 0;
        for (int from = 0; from < campaignIds.size(); from += CHUNK) {
            List<Long> chunk = campaignIds.subList(from, Math.min(from + CHUNK, campaignIds.size()));
            Map<Long, DailySpend> counters = spendCounter.readAll(target, chunk);
            Map<Long, Long> billedSpends = billedSpends(chunk, target);
            List<CampaignOverspend> overspends = new ArrayList<>();
            List<CampaignCounterMismatch> counterMismatches = new ArrayList<>();
            for (Long campaignId : chunk) {
                long billedSpend = billedSpends.getOrDefault(campaignId, 0L);
                long reserved = reservedByCampaign.get(campaignId);
                if (billedSpend > reserved) {
                    overspends.add(new CampaignOverspend(campaignId, reserved, billedSpend));
                    log.warn("event=BILLING_SPEND_RECON_OVERSPEND_MISMATCH businessDate={} campaignId={} reserved={} billed={}",
                            target, campaignId, reserved, billedSpend);
                }
                DailySpend counter = counters.get(campaignId);
                if (counter == null) {
                    missing++;
                    continue;
                }
                if (counter.spend() != billedSpend) {
                    counterMismatches.add(new CampaignCounterMismatch(campaignId, billedSpend, counter.spend()));
                    log.warn("event=BILLING_SPEND_RECON_MISMATCH businessDate={} campaignId={} billed={} counter={}",
                            target, campaignId, billedSpend, counter.spend());
                }
            }
            if (!overspends.isEmpty() || !counterMismatches.isEmpty()) {
                mismatchRecorder.record(target, jobExecutionId, now, overspends, counterMismatches);
                mismatches += overspends.size() + counterMismatches.size();
            }
        }
        if (missing > 0) {
            log.warn("event=BILLING_SPEND_RECON_HASH_MISSING businessDate={} missingCount={}", target, missing);
        }
        if (mismatches > 0) {
            log.error("event=BILLING_SPEND_RECON_DONE businessDate={} campaignCount={} mismatchCount={}",
                    target, campaignIds.size(), mismatches);
        } else {
            log.info("event=BILLING_SPEND_RECON_DONE businessDate={} campaignCount={} mismatchCount={}",
                    target, campaignIds.size(), mismatches);
        }
        return mismatches;
    }

    /*
     * runDate 의 이틀 전을 해제가 끝난 뒤의 등식으로 대조하고 기록한 초과 수를 돌려준다(7-1).
     *
     * 캠페인마다 그날 소진과 해제의 합이 예약액을 넘으면 CAMPAIGN_OVERSPEND 로 기록한다. 실제값은 소진과 해제의 합이다.
     * 자정 직전에 시작한 차감이 00:00 해제보다 늦게 커밋되면 해제가 그 차감을 모르고 계산된 채로 남는다. 그 차감은 소진을
     * 예약액 아래로 두어 전일 대사(reconcilePreviousDay)가 보지 못하고, 그 대사는 평소 해제보다 먼저 돈다. 그래서 해제가 끝나고
     * 진행 중이던 요청이 모두 끝난 뒤인 이틀 뒤에 다시 본다. 해제가 없는 캠페인은 전일 대사가 이미 본 것이라 대상이 아니다.
     * 이미 커밋된 과금이라 되돌리지 않고 기록만 한다. 같은 날을 다시 대조해도 불일치 행은 캠페인마다 하나다.
     */
    public int reconcileReleasedDay(LocalDate runDate, String jobName) {
        LocalDate target = runDate.minusDays(2);
        Map<Long, Long> reservedByCampaign = new HashMap<>();
        for (BudgetDailyPlan plan : planRepository.findByBusinessDate(target)) {
            reservedByCampaign.put(plan.getCampaignId(), plan.getDailyBudget());
        }
        if (reservedByCampaign.isEmpty()) {
            return 0;
        }
        List<Long> campaignIds = reservedByCampaign.keySet().stream().sorted().toList();
        Long jobExecutionId = findRunId(runDate, jobName);
        LocalDateTime now = LocalDateTime.now(clock);
        int overshoots = 0;
        for (int from = 0; from < campaignIds.size(); from += CHUNK) {
            List<Long> chunk = campaignIds.subList(from, Math.min(from + CHUNK, campaignIds.size()));
            Map<Long, Long> releases = new HashMap<>();
            for (CampaignSpend release : ledgerRepository.sumReleaseForCampaignsOn(chunk, target)) {
                releases.put(release.campaignId(), release.spend());
            }
            if (releases.isEmpty()) {
                continue;
            }
            Map<Long, Long> billedSpends = billedSpends(chunk, target);
            List<CampaignOverspend> overshoot = new ArrayList<>();
            for (Long campaignId : chunk) {
                long released = releases.getOrDefault(campaignId, 0L);
                long reserved = reservedByCampaign.get(campaignId);
                long out = billedSpends.getOrDefault(campaignId, 0L) + released;
                if (released > 0 && out > reserved) {
                    overshoot.add(new CampaignOverspend(campaignId, reserved, out));
                    log.warn("event=BILLING_SPEND_RECON_RELEASE_OVERSHOOT businessDate={} campaignId={} reserved={} spentAndReleased={}",
                            target, campaignId, reserved, out);
                }
            }
            if (!overshoot.isEmpty()) {
                mismatchRecorder.record(target, jobExecutionId, now, overshoot, List.of());
                overshoots += overshoot.size();
            }
        }
        if (overshoots > 0) {
            log.error("event=BILLING_SPEND_RECON_RELEASED_DONE businessDate={} campaignCount={} overshootCount={}",
                    target, campaignIds.size(), overshoots);
        } else {
            log.info("event=BILLING_SPEND_RECON_RELEASED_DONE businessDate={} campaignCount={} overshootCount={}",
                    target, campaignIds.size(), overshoots);
        }
        return overshoots;
    }

    // 작업 행은 스케줄러가 단계를 시작할 때 먼저 만든다. 찾지 못하면 NULL 로 남긴다(소프트 참조)
    private Long findRunId(LocalDate runDate, String jobName) {
        return batchExecutions.findByBusinessDate(runDate).stream()
                .filter(record -> record.jobName().equals(jobName))
                .map(BatchExecutionRecord::runId)
                .findFirst()
                .orElse(null);
    }

    private Map<Long, Long> billedSpends(List<Long> campaignIds, LocalDate businessDate) {
        Map<Long, Long> spends = new HashMap<>();
        for (CampaignSpend spend : deductionRepository.sumBilledForCampaignsOn(campaignIds, businessDate)) {
            spends.put(spend.campaignId(), spend.spend());
        }
        return spends;
    }
}
