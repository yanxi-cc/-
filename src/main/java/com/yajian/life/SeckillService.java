package com.yajian.life;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
@ConditionalOnProperty(name = "yajian.seckill.enabled", havingValue = "true")
class SeckillService {
    private final RedisSeckillQueue queue;
    private final VoucherOrderStore store;

    SeckillService(RedisSeckillQueue queue, VoucherOrderStore store) {
        this.queue = queue;
        this.store = store;
    }

    VoucherOrderStore.OrderView place(long voucherId, long userId) {
        if (voucherId <= 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "优惠券不存在");
        try {
            String orderId = UUID.randomUUID().toString();
            var admission = queue.reserve(voucherId, userId, orderId);
            if (admission.outcome() == RedisSeckillQueue.Outcome.UNINITIALIZED) {
                var campaign = store.campaign(voucherId)
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "优惠券不存在"));
                var previous = store.successfulOrder(voucherId, userId);
                if (previous.isPresent()) {
                    return new VoucherOrderStore.OrderView(previous.get(), voucherId, VoucherOrderStore.Status.CREATED, null);
                }
                if (!LocalDateTime.now(ZoneOffset.UTC).isBefore(campaign.endsAt())) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "秒杀活动已结束");
                }
                queue.initialize(voucherId, campaign);
                admission = queue.reserve(voucherId, userId, orderId);
            }
            return switch (admission.outcome()) {
                case RESERVED -> VoucherOrderStore.OrderView.pending(admission.orderId(), voucherId);
                case DUPLICATE -> status(admission.orderId(), userId);
                case NOT_STARTED -> throw new ResponseStatusException(HttpStatus.CONFLICT, "秒杀活动尚未开始");
                case ENDED -> throw new ResponseStatusException(HttpStatus.CONFLICT, "秒杀活动已结束");
                case SOLD_OUT -> throw new ResponseStatusException(HttpStatus.CONFLICT, "优惠券库存已抢完");
                case UNINITIALIZED -> throw restartable();
            };
        } catch (DataAccessException unavailable) {
            throw restartable();
        }
    }

    VoucherOrderStore.OrderView status(String orderId, long userId) {
        try {
            var finished = store.find(orderId, userId);
            if (finished.isPresent()) return finished.get();
            var pending = queue.pendingVoucher(orderId, userId);
            if (pending.isPresent()) return VoucherOrderStore.OrderView.pending(orderId, pending.get());
            // The consumer can commit and clear the pending marker between these reads.
            return store.find(orderId, userId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "订单不存在"));
        } catch (DataAccessException unavailable) {
            throw restartable();
        }
    }

    private static ResponseStatusException restartable() {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "秒杀服务暂时不可用，请稍后重试");
    }
}
