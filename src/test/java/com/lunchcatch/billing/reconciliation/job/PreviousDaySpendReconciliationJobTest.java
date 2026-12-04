package com.lunchcatch.billing.reconciliation.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.inOrder;

import com.lunchcatch.billing.reconciliation.service.SpendReconciliationService;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class PreviousDaySpendReconciliationJobTest {

    private static final LocalDate DAY = LocalDate.of(2026, 10, 20);

    @Mock SpendReconciliationService reconciliation;

    @Test
    void 전날_대조에_이어_해제_뒤_등식을_대조한다() {
        new PreviousDaySpendReconciliationJob(reconciliation).run(DAY);

        InOrder order = inOrder(reconciliation);
        order.verify(reconciliation).reconcilePreviousDay(DAY, PreviousDaySpendReconciliationJob.JOB_NAME);
        order.verify(reconciliation).reconcileReleasedDay(DAY, PreviousDaySpendReconciliationJob.JOB_NAME);
    }

    // 대사는 기록만 하고 예약과 후보 적재가 읽지 않는다. 묶음을 멈추면 그날 광고가 나가지 않는다(#1507)
    @Test
    void 실패해도_묶음을_이어간다() {
        assertThat(new PreviousDaySpendReconciliationJob(reconciliation).continueOnFailure()).isTrue();
    }
}
