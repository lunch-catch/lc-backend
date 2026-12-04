package com.lunchcatch.analytics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.lunchcatch.auth.CustomUserDetails;
import com.lunchcatch.auth.Role;
import java.sql.Date;
import java.time.LocalDate;
import java.time.LocalDateTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.annotation.Transactional;

@Transactional
class CampaignFunnelIntegrationTest extends AbstractAnalyticsIntegrationTest {

    private static final long CAMPAIGN_ID = 509001;
    private static final long OWNER_ID = 509001;
    private static final String PATH = "/v1/owner/campaigns/" + CAMPAIGN_ID + "/analytics/funnel";
    private static final LocalDate DAY = LocalDate.of(2026, 10, 1);
    private static final LocalDateTime NOON = DAY.atTime(12, 0);

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    @Qualifier("analyticsFilterChain")
    private SecurityFilterChain analyticsFilterChain;

    @Autowired
    @Qualifier("campaignFilterChain")
    private SecurityFilterChain campaignFilterChain;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM batch_execution_log WHERE job_name = 'DAILY_AGGREGATION' AND business_date BETWEEN ? AND ?",
                Date.valueOf(DAY), Date.valueOf(DAY.plusDays(40)));
    }

    @Test
    void 확정된_리포트의_합과_비율을_반환한다() throws Exception {
        aggregated(DAY);
        aggregated(DAY.plusDays(1));
        report(CAMPAIGN_ID, OWNER_ID, DAY, "FINALIZED", 6, 1, 4, 1, 0);
        report(CAMPAIGN_ID, OWNER_ID, DAY.plusDays(1), "FINALIZED", 4, 1, 2, 0, 1);
        report(CAMPAIGN_ID + 1, OWNER_ID, DAY, "FINALIZED", 100, 100, 100, 100, 100);

        mvc.perform(request(DAY, DAY.plusDays(1)).with(owner(OWNER_ID)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("SUCCESS"))
                .andExpect(jsonPath("$.data.campaignId").value(CAMPAIGN_ID))
                .andExpect(jsonPath("$.data.from").value("2026-10-01"))
                .andExpect(jsonPath("$.data.to").value("2026-10-02"))
                .andExpect(jsonPath("$.data.impressionCount").value(10))
                .andExpect(jsonPath("$.data.wishCount").value(2))
                .andExpect(jsonPath("$.data.passCount").value(6))
                .andExpect(jsonPath("$.data.issuedCount").value(1))
                .andExpect(jsonPath("$.data.redeemCount").value(1))
                .andExpect(jsonPath("$.data.wishRate").value(0.2))
                .andExpect(jsonPath("$.data.passRate").value(0.6))
                .andExpect(jsonPath("$.data.wishToIssueRate").value(0.5))
                .andExpect(jsonPath("$.data.issueToRedeemRate").value(1.0))
                .andExpect(jsonPath("$.data.status").doesNotExist())
                .andExpect(jsonPath("$.data.aggregatedAt").doesNotExist());
    }

    @Test
    void 일별_집계가_끝난_마지막_영업일까지_세고_그_범위를_돌려준다() throws Exception {
        aggregated(DAY);
        report(CAMPAIGN_ID, OWNER_ID, DAY, "FINALIZED", 3, 0, 0, 0, 0);
        report(CAMPAIGN_ID, OWNER_ID, DAY.plusDays(1), "AGGREGATING", 50, 0, 0, 0, 0);

        mvc.perform(request(DAY, DAY.plusDays(6)).with(owner(OWNER_ID)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.from").value("2026-10-01"))
                .andExpect(jsonPath("$.data.to").value("2026-10-01"))
                .andExpect(jsonPath("$.data.impressionCount").value(3));
    }

    @Test
    void 시작일이_집계가_끝난_마지막_영업일보다_뒤면_400이다() throws Exception {
        aggregated(DAY);

        mvc.perform(request(DAY.plusDays(1), DAY.plusDays(1)).with(owner(OWNER_ID)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ANALYTICS-001"));
    }

    @Test
    void 기록이_없는_캠페인은_건수_0과_null_비율을_반환한다() throws Exception {
        aggregated(DAY);

        mvc.perform(request(DAY, DAY).with(owner(OWNER_ID)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.impressionCount").value(0))
                .andExpect(jsonPath("$.data.wishCount").value(0))
                .andExpect(jsonPath("$.data.passCount").value(0))
                .andExpect(jsonPath("$.data.issuedCount").value(0))
                .andExpect(jsonPath("$.data.redeemCount").value(0))
                .andExpect(jsonPath("$.data.wishRate").isEmpty())
                .andExpect(jsonPath("$.data.passRate").isEmpty())
                .andExpect(jsonPath("$.data.wishToIssueRate").isEmpty())
                .andExpect(jsonPath("$.data.issueToRedeemRate").isEmpty());
    }

    @Test
    void 기간에_다른_점주의_리포트가_있으면_403이다() throws Exception {
        aggregated(DAY);
        report(CAMPAIGN_ID, OWNER_ID, DAY, "FINALIZED", 10, 2, 6, 1, 1);

        mvc.perform(request(DAY, DAY).with(owner(OWNER_ID + 1)))
                .andExpect(status().isForbidden());
    }

    /*
     * 다른 도메인을 부르지 않고 리포트 행으로 소유를 확인한다.
     * 기간에 행이 없으면 남의 캠페인도 자기 캠페인에 활동이 없던 기간과 같은 응답이라 존재 여부가 새지 않는다.
     */
    @Test
    void 기간에_리포트가_없으면_남의_캠페인도_자기_캠페인과_같은_0을_반환한다() throws Exception {
        aggregated(DAY);
        report(CAMPAIGN_ID, OWNER_ID, DAY.minusDays(1), "FINALIZED", 10, 2, 6, 1, 1);

        String other = mvc.perform(request(DAY, DAY).with(owner(OWNER_ID + 1)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String own = mvc.perform(request(DAY, DAY).with(owner(OWNER_ID)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        assertThat(other).isEqualTo(own);
    }

    @Test
    void 인증하지_않으면_401이고_다른_역할이면_403이다() throws Exception {
        mvc.perform(request(DAY, DAY)).andExpect(status().isUnauthorized());
        mvc.perform(request(DAY, DAY).with(user("member").roles("MEMBER"))).andExpect(status().isForbidden());
        mvc.perform(request(DAY, DAY).with(user("admin").roles("ADMIN"))).andExpect(status().isForbidden());
    }

    @ParameterizedTest
    @CsvSource({
            "?from=2026-10-01, COMMON-003",
            "?from=invalid&to=2026-10-01, COMMON-003",
            "?from=2026-10-02&to=2026-10-01, ANALYTICS-001",
            "?from=2026-10-01&to=2026-11-01, ANALYTICS-001"
    })
    void 필수값과_날짜_형식과_기간_한도를_검사한다(String query, String code) throws Exception {
        mvc.perform(get(PATH + query).with(owner(OWNER_ID)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(code));
    }

    @Test
    void 캠페인_ID는_양수여야_한다() throws Exception {
        mvc.perform(get("/v1/owner/campaigns/0/analytics/funnel")
                        .param("from", "2026-10-01").param("to", "2026-10-01")
                        .with(owner(OWNER_ID)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON-002"));
    }

    @Test
    void 성과_조회는_analytics_보안_체인만_소유한다() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", PATH);

        assertThat(analyticsFilterChain.matches(request)).isTrue();
        assertThat(campaignFilterChain.matches(request)).isFalse();
    }

    private MockHttpServletRequestBuilder request(LocalDate from, LocalDate to) {
        return get(PATH).param("from", from.toString()).param("to", to.toString());
    }

    private static RequestPostProcessor owner(long ownerId) {
        return user(new CustomUserDetails(ownerId, Role.OWNER));
    }

    private void aggregated(LocalDate businessDate) {
        jdbc.update("""
                INSERT INTO batch_execution_log
                    (job_name, business_date, status, finished_at, processed_count, owner_id, created_at, updated_at)
                VALUES ('DAILY_AGGREGATION', ?, 'SUCCESS', ?, 1, 'test-server', ?, ?)
                """, Date.valueOf(businessDate), NOON, NOON, NOON);
    }

    private void report(long campaignId, long ownerId, LocalDate businessDate, String status,
            long impressions, long wishes, long passes, long issued, long redeemed) {
        jdbc.update("""
                INSERT INTO campaign_daily_report
                    (campaign_id, owner_id, store_id, business_date, valid_impression_count,
                     billable_impression_count, wish_count, pass_count, issued_count, redeem_count,
                     report_status, finalized_at, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, campaignId, ownerId, ownerId, Date.valueOf(businessDate), impressions, impressions, wishes,
                passes, issued, redeemed, status, "FINALIZED".equals(status) ? NOON : null, NOON, NOON);
    }
}
