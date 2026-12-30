package com.lunchcatch.campaign.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;

@ExtendWith(MockitoExtension.class)
class CampaignActivationGuardTest {

    private static final Long CAMPAIGN_ID = 501L;
    private static final String KEY = "campaignActivationInFlight:501";

    @Mock
    private StringRedisTemplate redisTemplate;
    @Mock
    private ValueOperations<String, String> valueOperations;

    private CampaignActivationGuard guard;

    @BeforeEach
    void setUp() {
        guard = new CampaignActivationGuard(redisTemplate);
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
    }

    @Test
    @DisplayName("표시를 닫으면 남길 때 넣은 값을 넘겨 해제한다")
    void 닫으면_자기_표시만_해제한다() {
        ArgumentCaptor<String> token = ArgumentCaptor.forClass(String.class);
        when(valueOperations.setIfAbsent(anyString(), token.capture(), any(Duration.class))).thenReturn(true);

        guard.acquire(CAMPAIGN_ID).close();

        ArgumentCaptor<Object> released = ArgumentCaptor.forClass(Object.class);
        verify(redisTemplate).execute(any(RedisScript.class), eq(List.of(KEY)),
                released.capture());
        assertThat(released.getValue()).isEqualTo(token.getValue());
    }

    @Test
    @DisplayName("표시를 남길 때 Redis 장애면 통과시킨다")
    void 남길_때_Redis_장애면_통과시킨다() {
        when(valueOperations.setIfAbsent(anyString(), anyString(), any(Duration.class)))
                .thenThrow(new RedisConnectionFailureException("down"));

        assertThatCode(() -> guard.acquire(CAMPAIGN_ID).close()).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("해제할 때 Redis 장애여도 예외를 올리지 않는다")
    void 해제할_때_Redis_장애여도_예외를_올리지_않는다() {
        when(valueOperations.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(true);
        when(redisTemplate.execute(any(RedisScript.class), anyList(), any()))
                .thenThrow(new RedisConnectionFailureException("down"));

        assertThatCode(() -> guard.acquire(CAMPAIGN_ID).close()).doesNotThrowAnyException();
    }
}
