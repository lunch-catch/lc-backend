package com.lunchcatch.campaign.service;

import com.lunchcatch.auth.RedisFailureClassifier;
import com.lunchcatch.campaign.exception.CampaignErrorCode;
import com.lunchcatch.campaign.exception.CampaignException;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/*
 * 같은 캠페인의 활성화가 겹쳐 검수를 두 번 부르지 않도록 처리 중 표시를 남긴다(#1599).
 * 겹친 검수는 한쪽이 호출 한도에 걸려, 다른 쪽이 SCHEDULED 로 바꾼 캠페인에 DRAFT 를 응답할 수 있었다.
 *
 * TTL 은 표시를 못 지웠을 때를 위한 것이다. S3 와 Rekognition 의 호출 제한 시간(각 5초)보다 넉넉하게
 * 잡았고 측정한 값은 아니다.
 *
 * Redis 장애 시에는 통과시킨다(장애_처리_설계_가이드.md, 캐시 기본 처리). 상태 전이의 중복은 캠페인
 * 행 잠금이 계속 막는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CampaignActivationGuard {

    private static final String KEY_PREFIX = "campaignActivationInFlight:";
    private static final Duration TTL = Duration.ofSeconds(30);
    private static final RedisScript<Long> RELEASE_SCRIPT = loadReleaseScript();

    private final StringRedisTemplate redisTemplate;

    private static RedisScript<Long> loadReleaseScript() {
        DefaultRedisScript<Long> script = new DefaultRedisScript<>();
        script.setLocation(new ClassPathResource("scripts/campaign/activation_release.lua"));
        script.setResultType(Long.class);
        return script;
    }

    // 이미 처리 중이면 CAMPAIGN-017 로 거부한다. 돌려준 Mark 를 닫으면 표시가 지워진다.
    public Mark acquire(Long campaignId) {
        String key = KEY_PREFIX + campaignId;
        String token = UUID.randomUUID().toString();
        Boolean acquired;
        try {
            acquired = redisTemplate.opsForValue().setIfAbsent(key, token, TTL);
        } catch (DataAccessException e) {
            log.warn("event=CAMPAIGN_ACTIVATION_IN_FLIGHT_CHECK_FAILED campaignId={} reason={} fallback=PASS",
                    campaignId, RedisFailureClassifier.causeLabel(e), e);
            return () -> { };
        }
        if (Boolean.FALSE.equals(acquired)) {
            log.info("event=CAMPAIGN_ACTIVATE_FAILED reason=ALREADY_IN_PROGRESS errorCode={} campaignId={}",
                    CampaignErrorCode.ACTIVATION_IN_PROGRESS.getCode(), campaignId);
            throw new CampaignException(CampaignErrorCode.ACTIVATION_IN_PROGRESS);
        }
        return () -> release(campaignId, key, token);
    }

    private void release(Long campaignId, String key, String token) {
        try {
            redisTemplate.execute(RELEASE_SCRIPT, List.of(key), token);
        } catch (DataAccessException e) {
            log.warn("event=CAMPAIGN_ACTIVATION_IN_FLIGHT_CLEAR_FAILED campaignId={} reason={} fallback=WAIT_FOR_TTL",
                    campaignId, RedisFailureClassifier.causeLabel(e), e);
        }
    }

    public interface Mark extends AutoCloseable {

        @Override
        void close();
    }
}
