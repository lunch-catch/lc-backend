package com.lunchcatch.analytics.config;

import jakarta.validation.constraints.Positive;
import java.time.Duration;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * 퍼널 이벤트를 묶어 쓰는 값. 키는 {@code analytics.funnel-event.*} 이다.
 * 부하 시험이 이미지를 다시 만들지 않고 값을 바꿔 재려고 설정으로 뺐다(#1429).
 * 기본값은 로컬 실험에서 묶음 200건 근처에서 속도가 더 늘지 않은 것을 근거로 했고 AWS 에서 확인하지 않았다.
 *
 * @param batchSize     한 문장으로 넣는 최대 이벤트 수
 * @param flushInterval 묶음의 첫 이벤트를 꺼낸 뒤 더 모으며 기다리는 최대 시간
 */
@Validated
@ConfigurationProperties(prefix = "analytics.funnel-event")
public record FunnelEventBatchProperties(
        @Positive @DefaultValue("200") int batchSize,
        @DurationMin(millis = 1) @DefaultValue("1s") Duration flushInterval
) {
}
