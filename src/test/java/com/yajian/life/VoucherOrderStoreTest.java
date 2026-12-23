package com.yajian.life;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.JdbcTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

import static org.assertj.core.api.Assertions.assertThat;

@JdbcTest
@Import(VoucherOrderStore.class)
class VoucherOrderStoreTest {
    @Autowired
    private VoucherOrderStore orders;
    @Autowired
    private JdbcClient jdbc;

    @Test
    void replayAndDuplicateBuyerNeverDeductStockTwice() {
        jdbc.sql("UPDATE voucher SET stock = 2 WHERE id = 1").update();
        var first = reservation(1);
        var repeatedBuyer = reservation(1);

        assertThat(orders.complete(first)).isEqualTo(VoucherOrderStore.Decision.CREATED);
        assertThat(orders.complete(first)).isEqualTo(VoucherOrderStore.Decision.CREATED);
        assertThat(orders.complete(repeatedBuyer)).isEqualTo(
                new VoucherOrderStore.Decision(VoucherOrderStore.Reason.ALREADY_ORDERED, first.orderId()));
        assertThat(orders.complete(repeatedBuyer)).isEqualTo(
                new VoucherOrderStore.Decision(VoucherOrderStore.Reason.ALREADY_ORDERED, first.orderId()));
        assertThat(orders.campaign(1).orElseThrow().stock()).isEqualTo(1);
        assertThat(orders.find(first.orderId(), 2)).isEmpty();
        assertThat(orders.find(first.orderId(), 1).orElseThrow().status()).isEqualTo(VoucherOrderStore.Status.CREATED);
        assertThat(orders.find(repeatedBuyer.orderId(), 1).orElseThrow().status()).isEqualTo(VoucherOrderStore.Status.REJECTED);
    }

    @Test
    void databaseRejectsAnExtraReservationAtZeroStock() {
        jdbc.sql("UPDATE voucher SET stock = 1 WHERE id = 1").update();
        var accepted = reservation(1);
        var extra = reservation(2);

        assertThat(orders.complete(accepted)).isEqualTo(VoucherOrderStore.Decision.CREATED);
        assertThat(orders.complete(extra).reason()).isEqualTo(VoucherOrderStore.Reason.STOCK_EXHAUSTED);
        assertThat(orders.campaign(1).orElseThrow().stock()).isZero();
        assertThat(orders.find(extra.orderId(), 2).orElseThrow().reason())
                .isEqualTo(VoucherOrderStore.Reason.STOCK_EXHAUSTED);
    }

    @Test
    void activityWindowUsesReservationTime() {
        var early = new SeckillReservation(UUID.randomUUID().toString(), 1, 1,
                Instant.parse("2024-12-31T23:59:59Z").toEpochMilli());
        int stock = orders.campaign(1).orElseThrow().stock();

        assertThat(orders.complete(early).reason()).isEqualTo(VoucherOrderStore.Reason.OUTSIDE_WINDOW);
        assertThat(orders.campaign(1).orElseThrow().stock()).isEqualTo(stock);
    }

    private static SeckillReservation reservation(long userId) {
        return new SeckillReservation(UUID.randomUUID().toString(), 1, userId,
                Instant.parse("2026-12-23T00:00:00Z").toEpochMilli());
    }
}
