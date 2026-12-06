package com.lunchcatch.adserving.feed.exception;

import com.lunchcatch.global.exception.ErrorCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

@Getter
@RequiredArgsConstructor
public enum FeedErrorCode implements ErrorCode {

    ONBOARDING_REQUIRED(HttpStatus.FORBIDDEN, "ADSERVING-001", "온보딩을 완료한 뒤 피드를 이용할 수 있습니다."),
    LOCATION_REQUIRED(HttpStatus.UNPROCESSABLE_ENTITY, "ADSERVING-002", "위치를 설정한 뒤 피드를 이용할 수 있습니다."),
    RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "ADSERVING-003", "잠시 후 다시 시도해 주세요."),
    // 관리자 피드 진단(GET /v1/admin/feed-diagnosis/feeds)의 보관 기간 밖 시각이다. 명세에 있는 번호를 비우지 않으려고 먼저 둔다(#1573)
    DIAGNOSIS_OUT_OF_RETENTION(HttpStatus.UNPROCESSABLE_ENTITY, "ADSERVING-005", "조회할 수 있는 기간이 지났습니다."),
    // 노출 저장 대기열이 차서 받지 못했다(#1573). 코드 값은 명세가 정하기 전까지 임시로 정했다
    IMPRESSION_QUEUE_FULL(HttpStatus.SERVICE_UNAVAILABLE, "ADSERVING-006", "잠시 후 다시 보내 주세요.");

    private final HttpStatus httpStatus;
    private final String code;
    private final String message;
}
