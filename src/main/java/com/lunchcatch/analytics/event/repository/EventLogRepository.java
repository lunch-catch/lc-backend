package com.lunchcatch.analytics.event.repository;

import com.lunchcatch.analytics.event.EventType;
import com.lunchcatch.analytics.event.CampaignEventCounts;
import com.lunchcatch.analytics.event.entity.EventLogEntry;
import java.nio.ByteBuffer;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.LocalDate;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class EventLogRepository {

    private static final String INSERT = """
            INSERT INTO event_log (
                event_id, event_type, member_id, campaign_id, store_id, serve_id,
                wish_id, issue_id, coupon_event_id, member_coupon_id,
                occurred_at, created_at, updated_at
            ) VALUES (?, ?, ?, ?, ?, ?, ?, NULL, ?, ?, ?, ?, ?)
            """;

    private static final String INSERT_IGNORE_HEAD = """
            INSERT IGNORE INTO event_log (
                event_id, event_type, member_id, campaign_id, store_id, serve_id,
                wish_id, issue_id, coupon_event_id, member_coupon_id,
                occurred_at, created_at, updated_at
            ) VALUES\s""";
    private static final String INSERT_VALUES = "(?, ?, ?, ?, ?, ?, ?, NULL, ?, ?, ?, ?, ?)";
    private static final int INSERT_COLUMNS = 12;

    private static final String COUNT_DISTINCT_MEMBERS = """
            SELECT COUNT(DISTINCT member_id)
            FROM event_log
            WHERE occurred_at >= ? AND occurred_at < ? AND member_id IS NOT NULL
            """;

    private static final String COUNT_BY_TYPE = """
            SELECT COUNT(*)
            FROM event_log
            WHERE event_type = ? AND occurred_at >= ? AND occurred_at < ?
            """;
    private static final String COUNT_WISHES_BY_MEMBER = """
            SELECT member_id, COUNT(*) AS wish_count
            FROM event_log
            WHERE event_type = 'wish' AND occurred_at >= ? AND occurred_at < ? AND member_id IS NOT NULL
            GROUP BY member_id
            """;
    private static final String COUNT_WISHES_BY_CAMPAIGN = """
            SELECT campaign_id, COUNT(*) AS wish_count
            FROM event_log
            WHERE event_type = 'wish' AND occurred_at >= ? AND occurred_at < ? AND campaign_id IS NOT NULL
            GROUP BY campaign_id
            """;
    private static final String COUNT_CAMPAIGN_EVENTS = """
            SELECT COUNT(CASE WHEN event_type = 'impression' THEN 1 END) AS impression_count,
                   COUNT(CASE WHEN event_type = 'wish' THEN 1 END) AS wish_count,
                   COUNT(CASE WHEN event_type = 'pass' THEN 1 END) AS pass_count,
                   COUNT(CASE WHEN event_type = 'issue' THEN 1 END) AS issued_count,
                   COUNT(CASE WHEN event_type = 'redeem' THEN 1 END) AS redeem_count
            FROM event_log
            WHERE campaign_id = ? AND occurred_at >= ? AND occurred_at < ?
            """;

    private final JdbcTemplate jdbc;

    public EventLogRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public CampaignEventCounts countCampaignEvents(Long campaignId, LocalDate from, LocalDate to) {
        return jdbc.queryForObject(COUNT_CAMPAIGN_EVENTS,
                (rs, index) -> new CampaignEventCounts(rs.getLong("impression_count"), rs.getLong("wish_count"),
                        rs.getLong("pass_count"), rs.getLong("issued_count"), rs.getLong("redeem_count")),
                campaignId, Timestamp.valueOf(from.atStartOfDay()), Timestamp.valueOf(to.plusDays(1).atStartOfDay()));
    }

    // 영업일 하루(KST 자정부터 다음 자정 전까지)에 이벤트가 기록된 회원을 중복 없이 센다
    public long countDistinctMembers(LocalDate businessDate) {
        Long count = jdbc.queryForObject(COUNT_DISTINCT_MEMBERS, Long.class,
                Timestamp.valueOf(businessDate.atStartOfDay()),
                Timestamp.valueOf(businessDate.plusDays(1).atStartOfDay()));
        return count == null ? 0 : count;
    }

    // 영업일 하루(KST 자정부터 다음 자정 전까지)에 기록된 그 유형의 이벤트 행 수를 센다
    public long countByType(LocalDate businessDate, EventType eventType) {
        Long count = jdbc.queryForObject(COUNT_BY_TYPE, Long.class, eventType.value(),
                Timestamp.valueOf(businessDate.atStartOfDay()),
                Timestamp.valueOf(businessDate.plusDays(1).atStartOfDay()));
        return count == null ? 0 : count;
    }

    // 영업일 하루(KST 자정부터 다음 자정 전까지)에 기록된 wish 행 수를 회원마다 센다
    public Map<Long, Long> countWishesByMember(LocalDate businessDate) {
        Map<Long, Long> counts = new HashMap<>();
        jdbc.query(COUNT_WISHES_BY_MEMBER, rs -> {
            counts.put(rs.getLong("member_id"), rs.getLong("wish_count"));
        }, Timestamp.valueOf(businessDate.atStartOfDay()),
                Timestamp.valueOf(businessDate.plusDays(1).atStartOfDay()));
        return counts;
    }

    // 영업일 하루(KST 자정부터 다음 자정 전까지)에 기록된 wish 행 수를 캠페인마다 센다
    public Map<Long, Long> countWishesByCampaign(LocalDate businessDate) {
        Map<Long, Long> counts = new HashMap<>();
        jdbc.query(COUNT_WISHES_BY_CAMPAIGN, rs -> {
            counts.put(rs.getLong("campaign_id"), rs.getLong("wish_count"));
        }, Timestamp.valueOf(businessDate.atStartOfDay()),
                Timestamp.valueOf(businessDate.plusDays(1).atStartOfDay()));
        return counts;
    }

    public boolean insert(EventLogEntry entry) {
        try {
            jdbc.update(INSERT, statement -> bind(statement, entry));
            return true;
        } catch (DuplicateKeyException duplicate) {
            return false;
        }
    }

    /*
     * 여러 행을 INSERT IGNORE 문장 하나로 넣고 실제로 넣은 행 수를 돌려준다(#1429).
     * JDBC 배치는 드라이버가 여러 행으로 다시 써도 행마다의 결과를 돌려주지 않아 문장을 직접 만든다.
     * IGNORE 는 같은 event_id 말고 CHECK 위반도 그 행만 건너뛴다. 넣기 전에 EventLogWriter 가 식별자 조합을 검사한다.
     */
    public int insertIgnoringDuplicates(List<EventLogEntry> entries) {
        if (entries.isEmpty()) {
            return 0;
        }
        String sql = INSERT_IGNORE_HEAD + String.join(",", Collections.nCopies(entries.size(), INSERT_VALUES));
        return jdbc.update(sql, statement -> {
            for (int i = 0; i < entries.size(); i++) {
                bind(statement, entries.get(i), i * INSERT_COLUMNS);
            }
        });
    }

    /*
     * 주어진 event_id 가운데 이미 있는 것을 돌려준다(#1467).
     * 락을 잡지 않는 읽기라 묶음을 다시 쓰기 전에 불러도 다른 쓰기를 막지 않는다.
     */
    public Set<UUID> findExistingEventIds(List<UUID> eventIds) {
        if (eventIds.isEmpty()) {
            return Set.of();
        }
        String sql = "SELECT event_id FROM event_log WHERE event_id IN ("
                + String.join(",", Collections.nCopies(eventIds.size(), "?")) + ")";
        Set<UUID> existing = new HashSet<>();
        jdbc.query(sql, rs -> {
            existing.add(UUID.fromString(rs.getString("event_id")));
        }, eventIds.stream().map(UUID::toString).toArray());
        return existing;
    }

    private void bind(PreparedStatement statement, EventLogEntry entry) throws SQLException {
        bind(statement, entry, 0);
    }

    private void bind(PreparedStatement statement, EventLogEntry entry, int offset) throws SQLException {
        statement.setString(offset + 1, entry.eventId().toString());
        statement.setString(offset + 2, entry.eventType().value());
        setNullableLong(statement, offset + 3, entry.memberId());
        setNullableLong(statement, offset + 4, entry.campaignId());
        setNullableLong(statement, offset + 5, entry.storeId());
        setNullableBytes(statement, offset + 6, entry.serveId());
        setNullableLong(statement, offset + 7, entry.wishId());
        setNullableLong(statement, offset + 8, entry.couponEventId());
        setNullableLong(statement, offset + 9, entry.memberCouponId());
        statement.setTimestamp(offset + 10, Timestamp.valueOf(entry.occurredAt()));
        statement.setTimestamp(offset + 11, Timestamp.valueOf(entry.createdAt()));
        statement.setTimestamp(offset + 12, Timestamp.valueOf(entry.updatedAt()));
    }

    private void setNullableLong(PreparedStatement statement, int index, Long value) throws SQLException {
        if (value == null) {
            statement.setNull(index, Types.BIGINT);
            return;
        }
        statement.setLong(index, value);
    }

    private void setNullableBytes(PreparedStatement statement, int index, java.util.UUID value) throws SQLException {
        if (value == null) {
            statement.setNull(index, Types.BINARY);
            return;
        }
        statement.setBytes(index, ByteBuffer.allocate(16)
                .putLong(value.getMostSignificantBits())
                .putLong(value.getLeastSignificantBits())
                .array());
    }
}
