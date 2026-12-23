package com.yajian.life;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.apache.kafka.clients.admin.NewTopic;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "yajian.seckill.enabled", havingValue = "true")
class SeckillKafkaConfiguration {
    @Bean
    NewTopic voucherOrderTopic(@Value("${yajian.seckill.topic}") String topic) {
        return TopicBuilder.name(topic).partitions(3).replicas(1).build();
    }
}

@Component
@ConditionalOnProperty(name = "yajian.seckill.enabled", havingValue = "true")
class SeckillKafka {
    private static final Logger log = LoggerFactory.getLogger(SeckillKafka.class);
    private final RedisSeckillQueue queue;
    private final VoucherOrderStore store;
    private final KafkaTemplate<String, String> kafka;
    private final ObjectMapper json;
    private final String topic;
    private final String worker = UUID.randomUUID().toString();
    private String reclaimCursor = "0-0";
    private boolean groupReady;

    SeckillKafka(RedisSeckillQueue queue, VoucherOrderStore store, KafkaTemplate<String, String> kafka,
                 ObjectMapper json, @Value("${yajian.seckill.topic}") String topic) {
        this.queue = queue;
        this.store = store;
        this.kafka = kafka;
        this.json = json;
        this.topic = topic;
    }

    @Scheduled(fixedDelayString = "${yajian.seckill.relay-delay:250}")
    void relay() {
        try {
            if (!groupReady) {
                queue.ensureGroup();
                groupReady = true;
            }
            var entries = queue.read(worker, ReadOffset.from("0-0"));
            if (entries.isEmpty()) {
                var reclaimed = queue.reclaim(worker, reclaimCursor);
                reclaimCursor = reclaimed.cursor();
                entries = reclaimed.entries();
            }
            if (entries.isEmpty()) {
                entries = queue.read(worker, ReadOffset.lastConsumed());
            }
            for (var entry : entries) {
                if (!send(entry)) return;
                queue.acknowledge(entry.id());
            }
        } catch (DataAccessException failure) {
            if (RedisSeckillQueue.isRedisError(failure, "NOGROUP")) {
                groupReady = false;
                reclaimCursor = "0-0";
            }
            log.debug("Redis seckill relay unavailable", failure);
        }
    }

    private boolean send(RedisSeckillQueue.StreamEntry entry) {
        try {
            var reservation = entry.reservation();
            kafka.send(topic, Long.toString(reservation.voucherId()), json.writeValueAsString(reservation))
                    .get(6, TimeUnit.SECONDS);
            return true;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        } catch (org.apache.kafka.common.KafkaException | org.springframework.kafka.KafkaException
                 | JsonProcessingException | ExecutionException | TimeoutException failure) {
            log.warn("Voucher order {} remains pending in Redis. Kafka publish will retry.",
                    entry.reservation().orderId(), failure);
            return false;
        }
    }

    @KafkaListener(topics = "${yajian.seckill.topic}", groupId = "yajian-voucher-order-writers")
    void writeOrder(String payload) throws JsonProcessingException {
        var reservation = json.readValue(payload, SeckillReservation.class);
        var decision = store.complete(reservation);
        queue.complete(reservation, decision);
    }
}
