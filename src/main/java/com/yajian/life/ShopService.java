package com.yajian.life;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class ShopService {
    static final String SHOP_FIELDS = "id, name, category, address, business_hours, description";
    private static final String VOUCHER_FIELDS =
            "id, shop_id, title, discount_cents, minimum_spend_cents, stock, starts_at, ends_at";
    private static final int PAGE_SIZE = 12;
    private final JdbcClient jdbc;
    private final ShopLookup lookup;
    private final ShopCacheChanges cacheChanges;

    ShopService(JdbcClient jdbc, ShopLookup lookup, ShopCacheChanges cacheChanges) {
        this.jdbc = jdbc;
        this.lookup = lookup;
        this.cacheChanges = cacheChanges;
    }

    ShopPage list(String keyword, String category, int page) {
        List<Shop> shops = jdbc.sql("""
                SELECT %s FROM shop
                WHERE (:category = '' OR category = :category)
                  AND (:keyword = '' OR LOCATE(LOWER(:keyword), LOWER(name)) > 0
                                     OR LOCATE(LOWER(:keyword), LOWER(address)) > 0)
                ORDER BY id LIMIT :limit OFFSET :offset
                """.formatted(SHOP_FIELDS))
                .param("category", category.strip()).param("keyword", keyword.strip())
                .param("limit", PAGE_SIZE + 1).param("offset", (long) page * PAGE_SIZE)
                .query(Shop.class).list();
        boolean hasNext = shops.size() > PAGE_SIZE;
        return new ShopPage(hasNext ? List.copyOf(shops.subList(0, PAGE_SIZE)) : shops, page, hasNext);
    }

    ShopDetail detail(long id, String username) {
        Shop shop = shop(id);
        List<Voucher> vouchers = vouchers(jdbc.sql("""
                SELECT %s FROM voucher WHERE shop_id = :id AND ends_at > :now
                ORDER BY starts_at, id
                """.formatted(VOUCHER_FIELDS)).param("id", id)
                .param("now", LocalDateTime.now(ZoneOffset.UTC))).list();
        return new ShopDetail(shop, vouchers, username != null && ownsShop(id, username));
    }

    @Transactional
    Shop update(long id, String username, ShopUpdate request) {
        int count = jdbc.sql("""
                UPDATE shop
                SET name = :name, category = :category, address = :address,
                    business_hours = :businessHours, description = :description, cache_version = cache_version + 1
                WHERE id = :id AND merchant_id = (SELECT id FROM app_user WHERE username = :username)
                """)
                .param("name", request.name().strip()).param("category", request.category())
                .param("address", request.address().strip()).param("businessHours", request.businessHours().strip())
                .param("description", request.description().strip()).param("id", id).param("username", username)
                .update();
        if (count == 0) {
            requireOwner(id, username);
            return currentShop(id).shop();
        }
        ShopLookup.Snapshot updated = currentShop(id);
        cacheChanges.record(new ShopCacheChange(id, updated.version()));
        return updated.shop();
    }

    @Transactional
    Voucher publish(long id, String username, VoucherCreate request) {
        requireOwner(id, username);
        Instant startsAt = request.startsAt().truncatedTo(ChronoUnit.MILLIS);
        Instant endsAt = request.endsAt().truncatedTo(ChronoUnit.MILLIS);
        if (!endsAt.isAfter(startsAt) || !endsAt.isAfter(Instant.now())
                || startsAt.isBefore(Instant.parse("1000-01-01T00:00:00Z"))
                || !endsAt.isBefore(Instant.parse("+10000-01-01T00:00:00Z"))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "优惠券起止时间无效，结束时间须晚于开始时间和当前时间");
        }
        if (request.discountCents() >= request.minimumSpendCents()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "优惠金额须小于使用门槛");
        }
        var key = new GeneratedKeyHolder();
        try {
            jdbc.sql("""
                    INSERT INTO voucher (shop_id, title, discount_cents, minimum_spend_cents, stock, starts_at, ends_at)
                    VALUES (:id, :title, :discount, :minimum, :stock, :startsAt, :endsAt)
                    """)
                    .param("id", id).param("title", request.title().strip())
                    .param("discount", request.discountCents()).param("minimum", request.minimumSpendCents())
                    .param("stock", request.stock()).param("startsAt", LocalDateTime.ofInstant(startsAt, ZoneOffset.UTC))
                    .param("endsAt", LocalDateTime.ofInstant(endsAt, ZoneOffset.UTC)).update(key, "id");
        } catch (DuplicateKeyException duplicate) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "同名优惠券已在该生效时间发布", duplicate);
        }
        return vouchers(jdbc.sql("SELECT " + VOUCHER_FIELDS + " FROM voucher WHERE id = :id")
                .param("id", key.getKey().longValue())).single();
    }

    private static JdbcClient.MappedQuerySpec<Voucher> vouchers(JdbcClient.StatementSpec query) {
        return query.query((row, number) -> new Voucher(row.getLong("id"), row.getLong("shop_id"),
                row.getString("title"), row.getInt("discount_cents"), row.getInt("minimum_spend_cents"),
                row.getInt("stock"), row.getObject("starts_at", LocalDateTime.class).toInstant(ZoneOffset.UTC),
                row.getObject("ends_at", LocalDateTime.class).toInstant(ZoneOffset.UTC)));
    }

    private Shop shop(long id) {
        Shop result = lookup.find(id);
        if (result == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "商家不存在");
        }
        return result;
    }

    private ShopLookup.Snapshot currentShop(long id) {
        ShopLookup.Snapshot result = lookup.readDatabase(id);
        if (result.shop() == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "商家不存在");
        }
        return result;
    }

    private boolean ownsShop(long id, String username) {
        return jdbc.sql("""
                SELECT id FROM shop
                WHERE id = :id AND merchant_id = (SELECT id FROM app_user WHERE username = :username)
                """).param("id", id).param("username", username).query(Long.class).optional().isPresent();
    }

    private void requireOwner(long id, String username) {
        if (!ownsShop(id, username)) {
            currentShop(id);
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "只能管理自己名下的商家");
        }
    }

    record Shop(long id, String name, String category, String address, String businessHours, String description) {}
    record ShopPage(List<Shop> items, int page, boolean hasNext) {}
    record ShopDetail(Shop shop, List<Voucher> vouchers, boolean canManage) {}
    record Voucher(long id, long shopId, String title, int discountCents, int minimumSpendCents, int stock,
                   Instant startsAt, Instant endsAt) {}
    record ShopUpdate(
            @NotBlank @Size(max = 80) String name,
            @NotNull @Pattern(regexp = "咖啡茶饮|餐厅小馆|城市休闲") String category,
            @NotBlank @Size(max = 150) String address,
            @NotBlank @Size(max = 80) String businessHours,
            @NotBlank @Size(max = 500) String description) {}
    record VoucherCreate(
            @NotBlank @Size(max = 80) String title,
            @NotNull @Min(1) @Max(1_000_000) Integer discountCents,
            @NotNull @Min(2) @Max(1_000_000) Integer minimumSpendCents,
            @NotNull @Min(1) @Max(100_000) Integer stock,
            @NotNull Instant startsAt,
            @NotNull Instant endsAt) {}
}
