package com.lunchcatch.analytics.event.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.sql.ResultSet;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;

// 쿼리 자체는 EventLogBatchLockIntegrationTest 가 실제 MySQL 로 본다. 여기서는 DB 를 부르기 전의 분기와 돌려주는 값만 본다
class EventLogRepositoryTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final EventLogRepository repository = new EventLogRepository(jdbc);

    // 빈 목록은 IN () 이라 SQL 오류가 난다. 부르지 않고 빈 집합을 돌려준다
    @Test
    void 찾을_event_id_가_없으면_DB_를_부르지_않는다() {
        assertThat(repository.findExistingEventIds(List.of())).isEmpty();

        verifyNoInteractions(jdbc);
    }

    @Test
    void 받은_event_id_마다_자리표시자를_두고_찾은_것만_돌려준다() throws Exception {
        UUID found = UUID.randomUUID();
        UUID missing = UUID.randomUUID();
        ResultSet row = mock(ResultSet.class);
        when(row.getString("event_id")).thenReturn(found.toString());
        doAnswer(call -> {
            call.getArgument(1, RowCallbackHandler.class).processRow(row);
            return null;
        }).when(jdbc).query(any(String.class), any(RowCallbackHandler.class), any(Object[].class));

        assertThat(repository.findExistingEventIds(List.of(found, missing))).containsExactly(found);

        verify(jdbc).query(argThat((String sql) -> sql.endsWith("IN (?,?)")), any(RowCallbackHandler.class),
                eq(found.toString()), eq(missing.toString()));
    }
}
