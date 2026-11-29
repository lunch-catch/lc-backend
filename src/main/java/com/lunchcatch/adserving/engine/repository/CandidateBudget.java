package com.lunchcatch.adserving.engine.repository;

/*
 * 당일 광고 후보 하나의 예약액과 단가다(#837).
 * 그날 계획이 없으면 둘 다 0 이다.
 */
public record CandidateBudget(Long campaignId, long reservedAmount, long unitPrice) {
}
