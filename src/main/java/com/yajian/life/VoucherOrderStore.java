package com.yajian.life;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Repository
class VoucherOrderStore {
    private final JdbcClient jdbc;

    VoucherOrderStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Optional<Campaign> campaign(long voucherId) {
        return jdbc.sql("SELECT stock, starts_at, ends_at FROM voucher WHERE id = :id")
                .param("id", voucherId).query(Campaign.class).optional();
    }

    Optional<OrderView> find(String orderId, long userId) {
        return jdbc.sql("""
                SELECT order_id, voucher_id, 'CREATED' AS status, CAST(NULL AS CHAR(32)) AS reason
                FROM voucher_order WHERE order_id = :id AND user_id = :userId
                UNION ALL
                SELECT order_id, voucher_id, 'REJECTED' AS status, reason
                FROM voucher_order_rejection WHERE order_id = :id AND user_id = :userId
                """).param("id", orderId).param("userId", userId).query(OrderView.class).optional();
    }

    Optional<String> successfulOrder(long voucherId, long userId) {
        return jdbc.sql("SELECT order_id FROM voucher_order WHERE voucher_id = :voucher AND user_id = :user")
                .param("voucher", voucherId).param("user", userId).query(String.class).optional();
    }

    long accountId(String username) {
        return jdbc.sql("SELECT id FROM app_user WHERE username = :username")
                .param("username", username).query(Long.class).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "会话已失效，请重新登录"));
    }

    @Transactional
    Decision complete(SeckillReservation reservation) {
        Campaign campaign = jdbc.sql("""
                SELECT stock, starts_at, ends_at FROM voucher WHERE id = :id FOR UPDATE
                """).param("id", reservation.voucherId()).query(Campaign.class).optional()
                .orElseThrow(() -> new IllegalArgumentException("Reservation references an unknown voucher"));

        if (find(reservation.orderId(), reservation.userId()).isPresent()) {
            return existingDecision(reservation.orderId());
        }

        Optional<String> existingOrder = successfulOrder(reservation.voucherId(), reservation.userId());
        if (existingOrder.isPresent()) {
            return reject(reservation, Reason.ALREADY_ORDERED, existingOrder.get());
        }
        LocalDateTime reserved = fromMillis(reservation.reservedAt());
        if (reserved.isBefore(campaign.startsAt()) || !reserved.isBefore(campaign.endsAt())) {
            return reject(reservation, Reason.OUTSIDE_WINDOW, null);
        }
        int updated = jdbc.sql("UPDATE voucher SET stock = stock - 1 WHERE id = :id AND stock > 0")
                .param("id", reservation.voucherId()).update();
        if (updated == 0) {
            return reject(reservation, Reason.STOCK_EXHAUSTED, null);
        }
        bindReservation("""
                INSERT INTO voucher_order (order_id, voucher_id, user_id, reserved_at, created_at)
                VALUES (:id, :voucher, :user, :reserved, :created)
                """, reservation).param("created", LocalDateTime.now(ZoneOffset.UTC)).update();
        return Decision.CREATED;
    }

    private Decision existingDecision(String orderId) {
        return jdbc.sql("""
                SELECT reason, existing_order_id FROM voucher_order_rejection WHERE order_id = :id
                """).param("id", orderId).query(Decision.class).optional().orElse(Decision.CREATED);
    }

    private Decision reject(SeckillReservation reservation, Reason reason, String existingOrderId) {
        bindReservation("""
                INSERT INTO voucher_order_rejection
                (order_id, voucher_id, user_id, reserved_at, reason, existing_order_id)
                VALUES (:id, :voucher, :user, :reserved, :reason, :existing)
                """, reservation).param("reason", reason.name()).param("existing", existingOrderId).update();
        return new Decision(reason, existingOrderId);
    }

    private JdbcClient.StatementSpec bindReservation(String sql, SeckillReservation reservation) {
        return jdbc.sql(sql).param("id", reservation.orderId()).param("voucher", reservation.voucherId())
                .param("user", reservation.userId()).param("reserved", fromMillis(reservation.reservedAt()));
    }

    private static LocalDateTime fromMillis(long milliseconds) {
        return LocalDateTime.ofInstant(Instant.ofEpochMilli(milliseconds), ZoneOffset.UTC);
    }

    enum Status { PENDING, CREATED, REJECTED }
    enum Reason { ALREADY_ORDERED, STOCK_EXHAUSTED, OUTSIDE_WINDOW }

    record Campaign(int stock, LocalDateTime startsAt, LocalDateTime endsAt) {}

    record Decision(Reason reason, String existingOrderId) {
        static final Decision CREATED = new Decision(null, null);
    }

    record OrderView(String orderId, long voucherId, Status status, Reason reason) {
        static OrderView pending(String orderId, long voucherId) {
            return new OrderView(orderId, voucherId, Status.PENDING, null);
        }
    }
}
