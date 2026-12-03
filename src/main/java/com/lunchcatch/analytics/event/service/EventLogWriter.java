package com.lunchcatch.analytics.event.service;

import com.lunchcatch.analytics.event.EventRecord;
import com.lunchcatch.analytics.event.EventType;
import com.lunchcatch.analytics.event.EventWriteResult;
import com.lunchcatch.analytics.event.entity.EventLogEntry;
import com.lunchcatch.analytics.event.repository.EventLogRepository;
import com.lunchcatch.analytics.exception.AnalyticsErrorCode;
import com.lunchcatch.analytics.exception.AnalyticsException;
import com.lunchcatch.global.config.ClockConfig;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class EventLogWriter {

    private final EventLogRepository repository;
    private final Clock clock;

    public EventLogWriter(EventLogRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    /*
     * 퍼널 기록기가 모은 묶음을 문장 하나로 넣는다(#1429). 문장 하나가 커밋 하나라 트랜잭션을 따로 열지 않는다.
     * 식별자 조합이 틀린 이벤트는 그것만 빼고 센다. 묶음 전체를 거절하면 맞는 이벤트까지 잃는다.
     */
    public BatchResult writeBatch(List<EventRecord> records) {
        List<EventLogEntry> entries = validEntries(records);
        int invalid = records.size() - entries.size();
        if (entries.isEmpty()) {
            return new BatchResult(0, 0, invalid);
        }
        int inserted = repository.insertIgnoringDuplicates(entries);
        return new BatchResult(inserted, entries.size() - inserted, invalid);
    }

    /*
     * 실패한 묶음을 다시 쓴다(#1467). 시간 초과로 실패한 묶음도 실제로는 커밋되어 있을 수 있다.
     * 그대로 다시 넣으면 모든 행이 중복이 되어 행마다 공유 락을 잡는다. 그래서 이미 있는 행을 읽어 빼고 나머지만 넣는다.
     * 이미 있던 행은 앞 시도가 넣은 것으로 보고 inserted 로 센다.
     */
    public BatchResult rewriteBatch(List<EventRecord> records) {
        List<EventLogEntry> entries = validEntries(records);
        int invalid = records.size() - entries.size();
        if (entries.isEmpty()) {
            return new BatchResult(0, 0, invalid);
        }
        Set<UUID> written = repository.findExistingEventIds(entries.stream().map(EventLogEntry::eventId).toList());
        List<EventLogEntry> missing = entries.stream().filter(entry -> !written.contains(entry.eventId())).toList();
        int inserted = missing.isEmpty() ? 0 : repository.insertIgnoringDuplicates(missing);
        return new BatchResult(entries.size() - missing.size() + inserted, missing.size() - inserted, invalid);
    }

    private List<EventLogEntry> validEntries(List<EventRecord> records) {
        Instant receivedAt = clock.instant();
        List<EventLogEntry> entries = new ArrayList<>(records.size());
        for (EventRecord record : records) {
            if (isValid(record)) {
                entries.add(toEntry(record, receivedAt));
            }
        }
        return entries;
    }

    // 묶음 하나를 넣은 결과다. duplicated 는 같은 event_id 가 있어 넣지 않은 수이고 invalid 는 식별자 조합이 틀려 뺀 수다
    public record BatchResult(int inserted, int duplicated, int invalid) {
    }

    @Transactional
    public EventWriteResult write(List<EventRecord> records) {
        if (records == null) {
            throw invalidRequest();
        }
        return writeValidated(records);
    }

    private EventWriteResult writeValidated(List<EventRecord> records) {
        records.forEach(this::validate);
        Instant receivedAt = clock.instant();
        int accepted = 0;
        int duplicated = 0;

        for (EventRecord record : records) {
            EventLogEntry entry = toEntry(record, receivedAt);
            if (repository.insert(entry)) {
                accepted++;
            } else {
                duplicated++;
            }
        }
        return new EventWriteResult(accepted, duplicated);
    }

    private void validate(EventRecord record) {
        if (record == null
                || record.eventId() == null
                || record.eventType() == null
                || record.occurredAt() == null) {
            throw invalidRequest();
        }

        validatePositive(record.memberId());
        validatePositive(record.campaignId());
        validatePositive(record.storeId());
        validatePositive(record.wishId());
        validatePositive(record.couponEventId());
        validatePositive(record.memberCouponId());
        validateMember(record);
        validateTarget(record);
        validateWish(record);
        validateCoupon(record);
    }

    private boolean isValid(EventRecord record) {
        try {
            validate(record);
            return true;
        } catch (AnalyticsException invalid) {
            return false;
        }
    }

    private void validateMember(EventRecord record) {
        boolean valid = record.eventType() == EventType.ISSUE_OPEN
                ? record.memberId() == null
                : record.memberId() != null;
        if (!valid) {
            throw invalidRequest();
        }
    }

    private void validateTarget(EventRecord record) {
        boolean targetless = record.eventType() == EventType.ISSUE_OPEN
                || record.eventType() == EventType.MAP_VIEW
                || record.eventType() == EventType.WISHLIST_VIEW;
        boolean valid = targetless
                ? record.campaignId() == null && record.storeId() == null
                : record.campaignId() != null && record.storeId() != null;
        if (!valid) {
            throw invalidRequest();
        }
    }

    private void validateWish(EventRecord record) {
        boolean valid = switch (record.eventType()) {
            case WISH -> record.wishId() != null;
            case WISHLIST_VIEW -> true;
            default -> record.wishId() == null;
        };
        if (!valid) {
            throw invalidRequest();
        }
    }

    private void validateCoupon(EventRecord record) {
        boolean valid = switch (record.eventType()) {
            case ISSUE_OPEN -> record.couponEventId() != null && record.memberCouponId() == null;
            case ISSUE -> record.couponEventId() != null && record.memberCouponId() != null;
            case REDEEM, EXPIRE -> record.memberCouponId() != null;
            default -> record.couponEventId() == null && record.memberCouponId() == null;
        };
        if (!valid) {
            throw invalidRequest();
        }
    }

    private void validatePositive(Long value) {
        if (value != null && value <= 0) {
            throw invalidRequest();
        }
    }

    private EventLogEntry toEntry(EventRecord record, Instant receivedAt) {
        Instant occurredAt = record.occurredAt().isAfter(receivedAt)
                ? receivedAt
                : record.occurredAt();
        LocalDateTime occurredAtKst = LocalDateTime.ofInstant(occurredAt, ClockConfig.ZONE);
        LocalDateTime receivedAtKst = LocalDateTime.ofInstant(receivedAt, ClockConfig.ZONE);
        return new EventLogEntry(
                record.eventId(),
                record.eventType(),
                record.memberId(),
                record.campaignId(),
                record.storeId(),
                record.serveId(),
                record.wishId(),
                record.couponEventId(),
                record.memberCouponId(),
                occurredAtKst,
                receivedAtKst,
                receivedAtKst);
    }

    private AnalyticsException invalidRequest() {
        return new AnalyticsException(AnalyticsErrorCode.INVALID_EVENT_REQUEST);
    }
}
