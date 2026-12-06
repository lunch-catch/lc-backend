package com.lunchcatch.adserving.impression.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.lunchcatch.adserving.impression.exception.ImpressionQueueFullException;
import com.lunchcatch.adserving.impression.service.ImpressionService;
import com.lunchcatch.auth.CustomUserDetails;
import com.lunchcatch.auth.Role;
import com.lunchcatch.global.exception.GlobalExceptionHandler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class ImpressionControllerTest {

    private static final String BODY = """
            {"serveId":"01925f3a-7c1e-7b2a-9d4e-3f5a6b7c8da0","campaignId":101,
             "displayedAt":"2026-10-01T10:15:31.880+09:00","latitude":37.4979,"longitude":127.0276}""";

    private final ImpressionService impressions = mock(ImpressionService.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        CustomUserDetails user = new CustomUserDetails(42L, Role.MEMBER);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
        mvc = MockMvcBuilders.standaloneSetup(new ImpressionController(impressions))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver()).build();
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    // 오류 코드 ADSERVING-006 는 명세가 정하기 전까지 임시로 정한 값이다(#1573)
    @Test
    void 큐가_차면_503_과_Retry_After_5초를_준다_오류_코드는_임시() throws Exception {
        when(impressions.record(eq(42L), any())).thenThrow(new ImpressionQueueFullException());

        mvc.perform(post("/v1/impressions").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string(HttpHeaders.RETRY_AFTER, "5"))
                .andExpect(jsonPath("$.code").value("ADSERVING-006"));
    }
}
