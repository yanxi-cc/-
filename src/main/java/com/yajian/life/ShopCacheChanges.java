package com.yajian.life;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
class ShopCacheChanges {
    private static final Logger log = LoggerFactory.getLogger(ShopCacheChanges.class);
    private final JdbcClient jdbc;
    private final ApplicationEventPublisher events;
    private final ShopLookup lookup;
    private final RedisShopCache redis;

    ShopCacheChanges(JdbcClient jdbc, ApplicationEventPublisher events, ShopLookup lookup,
                     ObjectProvider<RedisShopCache> redis) {
        this.jdbc = jdbc;
        this.events = events;
        this.lookup = lookup;
        this.redis = redis.getIfAvailable();
    }

    void record(ShopCacheChange change) {
        if (redis != null) {
            jdbc.sql("""
                    INSERT INTO shop_cache_outbox (shop_id, shop_version, next_attempt_at)
                    VALUES (:shop, :version, :now)
                    """).param("shop", change.shopId()).param("version", change.version())
                    .param("now", LocalDateTime.now(ZoneOffset.UTC)).update();
        }
        events.publishEvent(change);
    }

    @TransactionalEventListener
    void afterCommit(ShopCacheChange change) {
        try {
            invalidate(change);
        } catch (DataAccessException unavailable) {
            log.info("Immediate shop cache invalidation failed for shop {}, version {}. The outbox will relay it.",
                    change.shopId(), change.version());
        }
    }

    void invalidate(ShopCacheChange change) {
        try {
            if (redis != null) {
                redis.invalidate(change.shopId(), change.version());
            }
        } finally {
            lookup.invalidateLocal(change.shopId(), change.version());
        }
    }
}

record ShopCacheChange(long shopId, long version) {}
