package com.yajian.life;

import java.util.UUID;

record SeckillReservation(String orderId, long voucherId, long userId, long reservedAt) {
    SeckillReservation {
        if (!UUID.fromString(orderId).toString().equals(orderId)
                || voucherId <= 0 || userId <= 0 || reservedAt <= 0) {
            throw new IllegalArgumentException("Invalid seckill reservation");
        }
    }
}
