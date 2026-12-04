package com.lunchcatch.billing.reconciliation.job;

import com.lunchcatch.billing.reconciliation.service.SpendReconciliationService;
import com.lunchcatch.ops.scheduler.DailyJob;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/*
 * 00:00 묶음의 전일 소진 대사 단계다(V52 102행 (4)). 순서 값은 102행 단계 번호 × 10 이다.
 * 전날 대조에 이어 이틀 전의 해제 뒤 등식도 본다(7-1). 평소에는 그날 해제(Order 50)보다 먼저 돌아서 이틀 전만 해제가 끝나 있다.
 *
 * 실패해도 묶음을 이어가므로 해제 뒤에 다시 돌 수 있다(#1507). 해제는 계획의 예약액을 바꾸지 않고, 해제 뒤에 온 차감은
 * 미과금이라 결과가 같다.
 * 다시 돌릴 때는 실패한 날의 영업일로 돌린다. 다음 날 실행은 그 날짜를 대조하지 않는다.
 * 기한은 실패한 다음 날까지다. 전날 카운터가 만든 때부터 사흘 뒤에 만료된다.
 */
@Component
@Order(40)
@RequiredArgsConstructor
public class PreviousDaySpendReconciliationJob implements DailyJob {

    static final String JOB_NAME = "BILLING_SPEND_RECON_PREV";

    private final SpendReconciliationService reconciliation;

    @Override
    public String jobName() {
        return JOB_NAME;
    }

    @Override
    public void run(LocalDate businessDate) {
        reconciliation.reconcilePreviousDay(businessDate, JOB_NAME);
        reconciliation.reconcileReleasedDay(businessDate, JOB_NAME);
    }

    // 불일치를 기록만 한다. 예약과 후보 적재는 이 결과를 읽지 않는다.
    @Override
    public boolean continueOnFailure() {
        return true;
    }
}
