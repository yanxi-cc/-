package com.yajian.life;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import java.security.Principal;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class ShopController {
    private final ShopService shops;

    ShopController(ShopService shops) {
        this.shops = shops;
    }

    @GetMapping("/api/shops")
    ShopService.ShopPage list(@RequestParam(defaultValue = "") @Size(max = 80) String keyword,
                              @RequestParam(defaultValue = "") @Size(max = 30) String category,
                              @RequestParam(defaultValue = "0") @Min(0) @Max(10_000) int page) {
        return shops.list(keyword, category, page);
    }

    @GetMapping("/api/shops/{id}")
    ShopService.ShopDetail detail(@PathVariable long id, Principal principal) {
        return shops.detail(id, principal == null ? null : principal.getName());
    }

    @PutMapping("/api/merchant/shops/{id}")
    ShopService.Shop update(@PathVariable long id, Principal principal,
                            @Valid @RequestBody ShopService.ShopUpdate request) {
        return shops.update(id, principal.getName(), request);
    }

    @PostMapping("/api/merchant/shops/{id}/vouchers")
    @ResponseStatus(HttpStatus.CREATED)
    ShopService.Voucher publish(@PathVariable long id, Principal principal,
                                @Valid @RequestBody ShopService.VoucherCreate request) {
        return shops.publish(id, principal.getName(), request);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ProblemDetail invalidBody(MethodArgumentNotValidException error) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "请检查标记的输入字段");
        problem.setProperty("fields", error.getBindingResult().getFieldErrors().stream()
                .map(field -> field.getField()).distinct().toList());
        return problem;
    }
}
