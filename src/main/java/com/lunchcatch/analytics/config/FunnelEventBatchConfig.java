package com.lunchcatch.analytics.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

// 퍼널 이벤트 묶음 값을 빈으로 올린다
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(FunnelEventBatchProperties.class)
public class FunnelEventBatchConfig {
}
