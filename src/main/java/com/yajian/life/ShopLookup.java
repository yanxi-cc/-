package com.yajian.life;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.google.common.hash.BloomFilter;
import com.google.common.hash.Funnels;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.stream.IntStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
class ShopLookup {
    private static final Logger log = LoggerFactory.getLogger(ShopLookup.class);
    private final JdbcClient jdbc;
    private final RedisShopCache shared;
    private final Cache<Long, Snapshot> local;
    private final Object[] locks = IntStream.range(0, 64).mapToObj(index -> new Object()).toArray();
    private final Counter localHits;
    private final Counter redisHits;
    private final Counter databaseLookups;
    private final Counter bloomRejections;
    private final Counter redisErrors;
    private volatile ShopIds shopIds;

    ShopLookup(JdbcClient jdbc, ObjectProvider<RedisShopCache> shared, MeterRegistry meters,
               @Value("${yajian.cache.local-ttl}") Duration localTtl,
               @Value("${yajian.cache.local-capacity}") long localCapacity) {
        this.jdbc = jdbc;
        this.shared = shared.getIfAvailable();
        this.local = Caffeine.newBuilder().maximumSize(localCapacity).expireAfterWrite(localTtl).build();
        this.localHits = meters.counter("yajian.shop.cache.lookups", "source", "caffeine");
        this.redisHits = meters.counter("yajian.shop.cache.lookups", "source", "redis");
        this.databaseLookups = meters.counter("yajian.shop.cache.lookups", "source", "database");
        this.bloomRejections = meters.counter("yajian.shop.cache.lookups", "source", "bloom");
        this.redisErrors = meters.counter("yajian.shop.cache.lookups", "source", "redis_error");
    }

    @EventListener(ApplicationReadyEvent.class)
    void loadShopIds() {
        try {
            List<Long> ids = jdbc.sql("SELECT id FROM shop").query(Long.class).list();
            BloomFilter<Long> bloom = BloomFilter.create(Funnels.longFunnel(), Math.max(100, ids.size()), 0.01);
            ids.forEach(bloom::put);
            long maxId = ids.stream().mapToLong(Long::longValue).max().orElse(0);
            shopIds = new ShopIds(bloom, maxId);
        } catch (DataAccessException failure) {
            log.warn("Shop ID preloading failed. Shop lookups will bypass Bloom filtering.", failure);
        }
    }

    ShopService.Shop find(long id) {
        if (id <= 0) return null;
        Snapshot cached = local.getIfPresent(id);
        if (cached != null) {
            localHits.increment();
            return cached.shop();
        }
        synchronized (lock(id)) {
            cached = local.getIfPresent(id);
            if (cached != null) {
                localHits.increment();
                return cached.shop();
            }
            ShopIds ids = shopIds;
            // New shops get increasing IDs. IDs above the preload watermark still reach the database.
            if (ids != null && id <= ids.maxId() && !ids.bloom().mightContain(id)) {
                bloomRejections.increment();
                return null;
            }
            Snapshot snapshot = readShared(id);
            if (snapshot == null) {
                databaseLookups.increment();
                snapshot = readDatabase(id);
                if (shared != null && !writeShared(id, snapshot)) {
                    // The Redis fence may be newer than the row read before a concurrent commit.
                    databaseLookups.increment();
                    return readDatabase(id).shop();
                }
            }
            local.put(id, snapshot);
            return snapshot.shop();
        }
    }

    Snapshot readDatabase(long id) {
        return jdbc.sql("SELECT " + ShopService.SHOP_FIELDS + ", cache_version FROM shop WHERE id = :id")
                .param("id", id)
                .query((row, number) -> new Snapshot(row.getLong("cache_version"),
                        new ShopService.Shop(row.getLong("id"), row.getString("name"), row.getString("category"),
                                row.getString("address"), row.getString("business_hours"), row.getString("description"))))
                .optional().orElse(Snapshot.MISSING);
    }

    void invalidateLocal(long id, long version) {
        synchronized (lock(id)) {
            Snapshot cached = local.getIfPresent(id);
            if (cached != null && cached.version() < version) {
                local.invalidate(id);
            }
        }
    }

    private Snapshot readShared(long id) {
        if (shared != null) {
            try {
                Snapshot cached = shared.find(id);
                if (cached != null) {
                    redisHits.increment();
                    return cached;
                }
            } catch (DataAccessException failure) {
                redisErrors.increment();
                log.debug("Redis shop read failed for {}", id, failure);
            }
        }
        return null;
    }

    private boolean writeShared(long id, Snapshot snapshot) {
        try {
            return shared.put(id, snapshot);
        } catch (DataAccessException failure) {
            redisErrors.increment();
            log.debug("Redis shop write failed for {}", id, failure);
            return true;
        }
    }

    private Object lock(long id) {
        return locks[Math.floorMod(Long.hashCode(id), locks.length)];
    }

    record Snapshot(long version, ShopService.Shop shop) {
        static final Snapshot MISSING = new Snapshot(0, null);
    }

    private record ShopIds(BloomFilter<Long> bloom, long maxId) {}
}
