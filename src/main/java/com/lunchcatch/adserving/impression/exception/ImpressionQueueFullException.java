package com.lunchcatch.adserving.impression.exception;

import com.lunchcatch.adserving.feed.exception.FeedErrorCode;
import com.lunchcatch.adserving.feed.exception.FeedException;

/*
 * 노출 저장 대기열이 차서 받지 못한 노출이다(#1573). 버리지 않고 클라이언트가 Retry-After 뒤에 다시 보내게 한다.
 * 같은 사용자가 같은 serveId 를 다시 보내도 한 번만 저장되므로 다시 보내도 두 번 세지 않는다.
 */
public class ImpressionQueueFullException extends FeedException {

    // 클라이언트가 처음 다시 보낼 때까지 기다릴 초다. 대기열이 차는 때는 DB 가 수 초에서 수 분 느린 때라 곧바로 보내면 다시 찬다
    public static final int RETRY_AFTER_SECONDS = 5;

    public ImpressionQueueFullException() {
        super(FeedErrorCode.IMPRESSION_QUEUE_FULL);
    }
}
