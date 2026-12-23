package com.yajian.life;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class SessionController {
    private final JdbcClient jdbc;
    private final boolean seckillEnabled;

    SessionController(JdbcClient jdbc, @Value("${yajian.seckill.enabled:false}") boolean seckillEnabled) {
        this.jdbc = jdbc;
        this.seckillEnabled = seckillEnabled;
    }

    @GetMapping("/api/session")
    ResponseEntity<SessionView> session(@AuthenticationPrincipal UserDetails principal, CsrfToken csrf) {
        Account account = principal == null ? null : jdbc.sql("""
                SELECT username, display_name, role FROM app_user WHERE username = :username
                """)
                .param("username", principal.getUsername())
                .query(Account.class)
                .optional()
                .orElse(null);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new SessionView(account, csrf.getHeaderName(), csrf.getToken(), seckillEnabled));
    }

    record Account(String username, String displayName, String role) {}
    record SessionView(Account account, String csrfHeader, String csrfToken, boolean seckillEnabled) {}
}
