package com.lunchcatch.analytics.query.controller;

import com.lunchcatch.analytics.query.dto.CampaignFunnelResponse;
import com.lunchcatch.analytics.query.service.CampaignFunnelQueryService;
import com.lunchcatch.auth.CustomUserDetails;
import com.lunchcatch.global.response.ResponseEnvelope;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Positive;
import java.time.LocalDate;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Tag(name = "점주 캠페인 분석", description = "일별 집계가 확정한 캠페인 성과를 조회합니다.")
public class CampaignFunnelController {

    private final CampaignFunnelQueryService service;

    public CampaignFunnelController(CampaignFunnelQueryService service) {
        this.service = service;
    }

    @GetMapping("/v1/owner/campaigns/{campaignId}/analytics/funnel")
    @Operation(summary = "캠페인 성과 조회", description = "확정된 일별 캠페인 리포트를 합산합니다. 최대 31일이며 "
            + "일별 집계가 끝난 마지막 영업일까지 세고 실제로 센 범위를 돌려줍니다.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "조회 성공"),
            @ApiResponse(responseCode = "400", description = "요청 형식 오류 또는 ANALYTICS-001: 조회 기간 오류. "
                    + "기간 안에 집계가 끝난 영업일이 없어도 같습니다."),
            @ApiResponse(responseCode = "401", description = "인증 필요"),
            @ApiResponse(responseCode = "403", description = "점주 권한이 없거나 기간의 리포트가 다른 점주의 것입니다.")
    })
    public ResponseEnvelope<CampaignFunnelResponse> funnel(
            @AuthenticationPrincipal CustomUserDetails user,
            @PathVariable @Positive Long campaignId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ResponseEnvelope.success(service.query(user.getId(), campaignId, from, to));
    }
}
