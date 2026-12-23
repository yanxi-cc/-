package com.yajian.life;

import java.net.URI;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
class SeckillController {
    private final ObjectProvider<SeckillService> seckill;
    private final VoucherOrderStore orders;

    SeckillController(ObjectProvider<SeckillService> seckill, VoucherOrderStore orders) {
        this.seckill = seckill;
        this.orders = orders;
    }

    @PostMapping("/api/vouchers/{voucherId}/seckill")
    ResponseEntity<VoucherOrderStore.OrderView> place(@PathVariable long voucherId,
                                                       @AuthenticationPrincipal UserDetails principal) {
        VoucherOrderStore.OrderView order = service().place(voucherId, userId(principal));
        HttpStatus status = order.status() == VoucherOrderStore.Status.PENDING ? HttpStatus.ACCEPTED : HttpStatus.OK;
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore())
                .location(URI.create("/api/orders/" + order.orderId())).body(order);
    }

    @GetMapping("/api/orders/{orderId}")
    ResponseEntity<VoucherOrderStore.OrderView> status(@PathVariable UUID orderId,
                                                        @AuthenticationPrincipal UserDetails principal) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(service().status(orderId.toString(), userId(principal)));
    }

    private long userId(UserDetails principal) {
        return principal instanceof AccountPrincipal account
                ? account.id() : orders.accountId(principal.getUsername());
    }

    private SeckillService service() {
        SeckillService service = seckill.getIfAvailable();
        if (service == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "请使用 MySQL、Redis 和 Kafka 环境体验秒杀");
        }
        return service;
    }
}
