package com.yajian.life;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataRetrievalFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "yajian.cache.distributed", havingValue = "true")
class RedisShopCache {
    private static final long NEGATIVE_TTL_MS = Duration.ofSeconds(30).toMillis();

    private static final RedisScript<Long> WRITE = RedisScript.of("""
            local floor = tonumber(redis.call('GET', KEYS[1]) or '0')
            local current = tonumber(redis.call('HGET', KEYS[2], 'version') or '0')
            local incoming = tonumber(ARGV[1])
            if incoming < floor or incoming < current then
                return 0
            end
            redis.call('HSET', KEYS[2], 'version', ARGV[1], 'payload', ARGV[2])
            redis.call('PEXPIRE', KEYS[2], ARGV[3])
            return 1
            """, Long.class);

    private static final RedisScript<Long> INVALIDATE = RedisScript.of("""
            local floor = tonumber(redis.call('GET', KEYS[1]) or '0')
            local incoming = tonumber(ARGV[1])
            if incoming > floor then
                redis.call('SET', KEYS[1], ARGV[1])
            end
            local current = tonumber(redis.call('HGET', KEYS[2], 'version') or '0')
            if current < math.max(floor, incoming) then
                return redis.call('DEL', KEYS[2])
            end
            return 0
            """, Long.class);

    private final StringRedisTemplate redis;
    private final ObjectMapper json;

    RedisShopCache(StringRedisTemplate redis, ObjectMapper json) {
        this.redis = redis;
        this.json = json;
    }

    ShopLookup.Snapshot find(long id) {
        String payload = redis.<String, String>opsForHash().get(key(id) + ":value", "payload");
        if (payload == null) return null;
        try {
            return json.readValue(payload, ShopLookup.Snapshot.class);
        } catch (JsonProcessingException failure) {
            throw new DataRetrievalFailureException("Invalid shop cache record for shop " + id, failure);
        }
    }

    boolean put(long id, ShopLookup.Snapshot snapshot) {
        String payload;
        try {
            payload = json.writeValueAsString(snapshot);
        } catch (JsonProcessingException failure) {
            throw new IllegalStateException("Could not encode shop cache record", failure);
        }
        long ttlMs = snapshot.shop() == null ? NEGATIVE_TTL_MS
                : Duration.ofSeconds(300 + Math.floorMod(id, 61)).toMillis();
        return Long.valueOf(1).equals(redis.execute(WRITE, keys(id), Long.toString(snapshot.version()),
                payload, Long.toString(ttlMs)));
    }

    void invalidate(long id, long version) {
        redis.execute(INVALIDATE, keys(id), Long.toString(version));
    }

    private static List<String> keys(long id) {
        String prefix = key(id);
        return List.of(prefix + ":version", prefix + ":value");
    }

    private static String key(long id) {
        return "yajian:shop:{" + id + "}";
    }
}
