package com.lunchcatch.store.contract;

import java.math.BigDecimal;

/** 당일 광고 후보에 넣을 가게 정보이며 검증된 LOGO가 없으면 storeImageUrl은 null이다. */
public record StoreAdCandidateInfo(Long storeId, String storeName, String categoryCode,
        String storeImageUrl, BigDecimal latitude, BigDecimal longitude) { }