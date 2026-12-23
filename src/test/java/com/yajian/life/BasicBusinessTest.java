package com.yajian.life;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class BasicBusinessTest {
    @LocalServerPort
    private int port;
    @Autowired
    private ObjectMapper mapper;

    @Test
    void visitorsCanBrowseSearchAndReadVouchers() throws Exception {
        try (Browser browser = new Browser()) {
            var home = browser.get("/");
            assertThat(home.statusCode()).isEqualTo(200);
            assertThat(home.body()).contains("街巷里的好店", "/app.js");
            var shops = browser.get("/api/shops?keyword=%E6%A2%A7%E6%A1%90");
            assertThat(shops.statusCode()).isEqualTo(200);
            assertThat(json(shops).path("items")).hasSize(1);
            assertThat(json(shops).at("/items/0/name").asText()).isEqualTo("林间咖啡");
            assertThat(json(browser.get("/api/shops?category=%E5%9F%8E%E5%B8%82%E4%BC%91%E9%97%B2"))
                    .path("items")).hasSize(1);
            assertThat(browser.get("/api/shops?page=-1").statusCode()).isEqualTo(400);
            JsonNode detail = json(browser.get("/api/shops/1"));
            assertThat(detail.path("canManage").asBoolean()).isFalse();
            assertThat(detail.path("vouchers")).isNotEmpty();
            assertThat(browser.get("/api/shops/99999").statusCode()).isEqualTo(404);
        }
    }

    @Test
    void loginLogoutAndRoleChecksUseTheRealSession() throws Exception {
        try (Browser browser = new Browser()) {
            assertThat(browser.login("visitor", "wrong").statusCode()).isEqualTo(401);
            assertThat(browser.login("visitor", "yajian-demo").statusCode()).isEqualTo(204);
            assertThat(json(browser.get("/api/session")).at("/account/role").asText()).isEqualTo("USER");
            assertThat(browser.write("PUT", "/api/merchant/shops/1", shopUpdate()).statusCode()).isEqualTo(403);
            assertThat(browser.write("POST", "/api/session/logout", null).statusCode()).isEqualTo(204);
            assertThat(json(browser.get("/api/session")).path("account").isNull()).isTrue();
            assertThat(browser.write("PUT", "/api/merchant/shops/1", shopUpdate()).statusCode()).isEqualTo(401);
        }
    }

    @Test
    void ownerCanUpdateAndPublishAndRepeatedRequestsDoNotPublishTwice() throws Exception {
        try (Browser merchant = new Browser(); Browser publicReader = new Browser()) {
            assertThat(merchant.login("merchant", "yajian-demo").statusCode()).isEqualTo(204);
            assertThat(json(merchant.get("/api/shops/1")).path("canManage").asBoolean()).isTrue();
            assertThat(json(merchant.get("/api/shops/2")).path("canManage").asBoolean()).isFalse();
            assertThat(merchant.write("PUT", "/api/merchant/shops/2", shopUpdate()).statusCode()).isEqualTo(403);
            assertThat(merchant.write("PUT", "/api/merchant/shops/1", shopUpdate()).statusCode()).isEqualTo(200);
            assertThat(json(publicReader.get("/api/shops/1")).at("/shop/businessHours").asText())
                    .isEqualTo("10:00–20:00");

            String title = "周末限定券 " + UUID.randomUUID();
            Instant startsAt = Instant.now().minusSeconds(60);
            Instant endsAt = startsAt.plus(Duration.ofDays(3));
            Map<String, Object> voucher = Map.of("title", title, "discountCents", 1000,
                    "minimumSpendCents", 3800, "stock", 20, "startsAt", startsAt, "endsAt", endsAt);
            String path = "/api/merchant/shops/1/vouchers";
            assertThat(merchant.write("POST", "/api/merchant/shops/2/vouchers", voucher).statusCode()).isEqualTo(403);
            assertThat(merchant.write("POST", path, Map.of("title", "不完整")).statusCode()).isEqualTo(400);
            var created = merchant.write("POST", path, voucher);
            assertThat(created.statusCode()).isEqualTo(201);
            assertThat(json(created).path("stock").asInt()).isEqualTo(20);
            assertThat(json(created).path("id").asLong()).isPositive();
            assertThat(merchant.write("POST", path, voucher).statusCode()).isEqualTo(409);
            assertThat(json(publicReader.get("/api/shops/1")).path("vouchers"))
                    .filteredOn(item -> item.path("title").asText().equals(title)).hasSize(1);
        }
    }

    private static Map<String, String> shopUpdate() {
        return Map.of("name", "林间咖啡", "category", "咖啡茶饮", "address", "梧桐路 16 号",
                "businessHours", "10:00–20:00", "description", "每天新鲜烘焙。");
    }

    private JsonNode json(HttpResponse<String> response) throws Exception {
        return mapper.readTree(response.body());
    }

    private final class Browser implements AutoCloseable {
        private final HttpClient http = HttpClient.newBuilder().cookieHandler(new CookieManager())
                .version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(5)).build();

        HttpResponse<String> get(String path) throws Exception {
            return http.send(request(path).GET().build(), HttpResponse.BodyHandlers.ofString());
        }

        HttpResponse<String> login(String username, String password) throws Exception {
            return http.send(writeRequest("/api/session").header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString("username=" + username + "&password=" + password)).build(),
                    HttpResponse.BodyHandlers.ofString());
        }

        HttpResponse<String> write(String method, String path, Object body) throws Exception {
            var request = writeRequest(path);
            if (body == null) {
                request.method(method, HttpRequest.BodyPublishers.noBody());
            } else {
                request.header("Content-Type", "application/json")
                        .method(method, HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)));
            }
            return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }

        private HttpRequest.Builder request(String path) {
            return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(Duration.ofSeconds(10));
        }

        private HttpRequest.Builder writeRequest(String path) throws Exception {
            JsonNode session = json(get("/api/session"));
            return request(path).header(session.path("csrfHeader").asText(), session.path("csrfToken").asText());
        }

        @Override
        public void close() {
            http.close();
        }
    }
}
