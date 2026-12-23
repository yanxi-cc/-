package com.yajian.life;

import java.time.Duration;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.connection.stream.Consumer;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.connection.stream.StreamReadOptions;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StreamOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "yajian.seckill.enabled", havingValue = "true")
class RedisSeckillQueue {
    private static final String PREFIX = "yajian:{seckill}:";
    private static final String STREAM = PREFIX + "reservations";
    private static final String PENDING = PREFIX + "pending";
    private static final String GROUP = "seckill-kafka-relay";
    private static final StreamReadOptions READ_BATCH = StreamReadOptions.empty().count(16);
    private static final RedisScript<Long> INITIALIZE = script("initialize", Long.class);
    private static final RedisScript<Long> FINALIZE = script("finalize", Long.class);
    private static final RedisScript<Long> ACKNOWLEDGE = script("acknowledge", Long.class);
    private static final RedisScript<List> RESERVE = script("reserve", List.class);
    private static final RedisScript<List> RECLAIM = RedisScript.of("""
            return redis.call('XAUTOCLAIM', KEYS[1], ARGV[1], ARGV[2], '15000', ARGV[3], 'COUNT', '16')
            """, List.class);

    private final StringRedisTemplate redis;
    private final StreamOperations<String, String, String> stream;

    RedisSeckillQueue(StringRedisTemplate redis) {
        this.redis = redis;
        this.stream = redis.opsForStream();
    }

    void initialize(long voucherId, VoucherOrderStore.Campaign snapshot) {
        long starts = snapshot.startsAt().toInstant(ZoneOffset.UTC).toEpochMilli();
        long ends = snapshot.endsAt().toInstant(ZoneOffset.UTC).toEpochMilli();
        redis.execute(INITIALIZE, List.of(campaignKey(voucherId)), Integer.toString(snapshot.stock()),
                Long.toString(starts), Long.toString(ends), Long.toString(ends + Duration.ofDays(1).toMillis()));
    }

    Admission reserve(long voucherId, long userId, String orderId) {
        List<?> result = redis.execute(RESERVE, List.of(campaignKey(voucherId), STREAM, PENDING),
                Long.toString(userId), Long.toString(voucherId), orderId);
        if (result == null || result.isEmpty()) {
            throw new IllegalStateException("Redis did not return an admission result");
        }
        return new Admission(Outcome.valueOf((String) result.getFirst()),
                result.size() == 2 ? (String) result.get(1) : null);
    }

    Optional<Long> pendingVoucher(String orderId, long userId) {
        String owner = redis.<String, String>opsForHash().get(PENDING, orderId);
        String prefix = userId + ":";
        if (owner == null || !owner.startsWith(prefix)) return Optional.empty();
        return Optional.of(Long.parseLong(owner.substring(prefix.length())));
    }

    void complete(SeckillReservation reservation, VoucherOrderStore.Decision decision) {
        String outcome = decision.reason() == null ? "CREATED" : decision.reason().name();
        redis.execute(FINALIZE, List.of(campaignKey(reservation.voucherId()), PENDING), reservation.orderId(),
                Long.toString(reservation.userId()), Long.toString(reservation.voucherId()), outcome,
                decision.existingOrderId() == null ? "" : decision.existingOrderId());
    }

    void ensureGroup() {
        try {
            redis.execute((RedisCallback<String>) connection -> connection.streamCommands()
                    .xGroupCreate(redis.getStringSerializer().serialize(STREAM), GROUP, ReadOffset.from("0-0"), true));
        } catch (DataAccessException failure) {
            if (!isRedisError(failure, "BUSYGROUP")) throw failure;
        }
    }

    List<StreamEntry> read(String worker, ReadOffset offset) {
        var records = stream.read(Consumer.from(GROUP, worker), READ_BATCH, StreamOffset.create(STREAM, offset));
        if (records == null) return List.of();
        return records.stream().map(record -> new StreamEntry(record.getId().getValue(),
                event(record.getValue()))).toList();
    }

    Reclaimed reclaim(String worker, String cursor) {
        List<?> result = redis.execute(RECLAIM, List.of(STREAM), GROUP, worker, cursor);
        if (result == null) return new Reclaimed("0-0", List.of());
        List<?> records = (List<?>) result.get(1);
        return new Reclaimed((String) result.getFirst(), records.stream().map(RedisSeckillQueue::reclaimedEntry).toList());
    }

    void acknowledge(String id) {
        redis.execute(ACKNOWLEDGE, List.of(STREAM), GROUP, id);
    }

    static boolean isRedisError(DataAccessException failure, String code) {
        return String.valueOf(failure.getMostSpecificCause().getMessage()).contains(code);
    }

    private static StreamEntry reclaimedEntry(Object raw) {
        List<?> record = (List<?>) raw;
        List<?> fields = (List<?>) record.get(1);
        var values = new java.util.HashMap<String, String>();
        for (int index = 0; index < fields.size(); index += 2) {
            values.put((String) fields.get(index), (String) fields.get(index + 1));
        }
        return new StreamEntry((String) record.getFirst(), event(values));
    }

    private static SeckillReservation event(Map<String, String> fields) {
        return new SeckillReservation(fields.get("orderId"), Long.parseLong(fields.get("voucherId")),
                Long.parseLong(fields.get("userId")), Long.parseLong(fields.get("reservedAt")));
    }

    private static <T> RedisScript<T> script(String filename, Class<T> type) {
        return RedisScript.of(new ClassPathResource("redis/seckill-" + filename + ".lua"), type);
    }

    private static String campaignKey(long voucherId) {
        return PREFIX + "voucher:" + voucherId;
    }

    enum Outcome { RESERVED, DUPLICATE, UNINITIALIZED, NOT_STARTED, ENDED, SOLD_OUT }
    record Admission(Outcome outcome, String orderId) {}
    record StreamEntry(String id, SeckillReservation reservation) {}
    record Reclaimed(String cursor, List<StreamEntry> entries) {}
}
