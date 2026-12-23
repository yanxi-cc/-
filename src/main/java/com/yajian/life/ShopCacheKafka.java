package com.yajian.life;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.KafkaException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.util.backoff.FixedBackOff;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "yajian.cache.distributed", havingValue = "true")
class ShopCacheKafkaConfiguration {
    @Bean
    NewTopic shopCacheInvalidations(@Value("${yajian.cache.topic}") String topic) {
        return TopicBuilder.name(topic).partitions(1).replicas(1).build();
    }

    @Bean
    DefaultErrorHandler shopCacheRetryHandler() {
        var handler = new DefaultErrorHandler(new FixedBackOff(1000, FixedBackOff.UNLIMITED_ATTEMPTS));
        handler.addNotRetryableExceptions(JsonProcessingException.class, IllegalArgumentException.class);
        return handler;
    }
}

@Component
@ConditionalOnProperty(name = "yajian.cache.distributed", havingValue = "true")
class ShopCacheKafka {
    private static final Logger log = LoggerFactory.getLogger(ShopCacheKafka.class);
    private static final Duration LEASE = Duration.ofSeconds(30);
    private final JdbcClient jdbc;
    private final KafkaTemplate<String, String> kafka;
    private final ObjectMapper json;
    private final ShopCacheChanges changes;
    private final String topic;

    ShopCacheKafka(JdbcClient jdbc, KafkaTemplate<String, String> kafka, ObjectMapper json,
                   ShopCacheChanges changes, @Value("${yajian.cache.topic}") String topic) {
        this.jdbc = jdbc;
        this.kafka = kafka;
        this.json = json;
        this.changes = changes;
        this.topic = topic;
    }

    @KafkaListener(topics = "${yajian.cache.topic}", groupId = "yajian-shop-cache-${yajian.cache.instance-id}")
    void receive(String payload) throws JsonProcessingException {
        ShopCacheChange change = json.readValue(payload, ShopCacheChange.class);
        if (change.shopId() <= 0 || change.version() <= 0) {
            throw new IllegalArgumentException("Invalid shop cache change");
        }
        changes.invalidate(change);
    }

    @Scheduled(fixedDelayString = "${yajian.cache.outbox-delay:1000}")
    void relay() {
        LocalDateTime now = now();
        var due = jdbc.sql("""
                SELECT id, shop_id, shop_version AS version, attempts FROM shop_cache_outbox
                WHERE next_attempt_at <= :now ORDER BY next_attempt_at, id LIMIT 20
                """).param("now", now).query(Pending.class).list();
        for (Pending event : due) {
            if (claim(event)) {
                if (!send(event)) return;
                jdbc.sql("DELETE FROM shop_cache_outbox WHERE id = :id").param("id", event.id()).update();
            }
        }
    }

    private boolean claim(Pending event) {
        LocalDateTime now = now();
        return jdbc.sql("""
                UPDATE shop_cache_outbox SET attempts = attempts + 1, next_attempt_at = :lease
                WHERE id = :id AND attempts = :attempts AND next_attempt_at <= :now
                """).param("lease", now.plus(LEASE)).param("id", event.id())
                .param("attempts", event.attempts()).param("now", now).update() == 1;
    }

    private boolean send(Pending event) {
        try {
            var change = new ShopCacheChange(event.shopId(), event.version());
            kafka.send(topic, Long.toString(change.shopId()), json.writeValueAsString(change))
                    .get(6, TimeUnit.SECONDS);
            return true;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        } catch (KafkaException | org.springframework.kafka.KafkaException | JsonProcessingException
                 | ExecutionException | TimeoutException failure) {
            int attempt = event.attempts() + 1;
            int delay = Math.min(30, 1 << Math.min(attempt, 5));
            jdbc.sql("""
                    UPDATE shop_cache_outbox SET next_attempt_at = :retryAt
                    WHERE id = :id AND attempts = :attempt
                    """).param("retryAt", now().plusSeconds(delay)).param("id", event.id())
                    .param("attempt", attempt).update();
            log.warn("Shop cache event {} failed to publish on attempt {}. Retrying in {}s.",
                    event.id(), attempt, delay, failure);
            return false;
        }
    }

    private static LocalDateTime now() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }

    record Pending(long id, long shopId, long version, int attempts) {}
}
