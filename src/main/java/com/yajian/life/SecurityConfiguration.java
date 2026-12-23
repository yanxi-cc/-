package com.yajian.life;

import jakarta.servlet.DispatcherType;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.logout.HttpStatusReturningLogoutSuccessHandler;

@Configuration(proxyBeanMethods = false)
class SecurityConfiguration {
    @Bean
    BCryptPasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    UserDetailsService users(JdbcClient jdbc) {
        return username -> jdbc.sql("""
                SELECT id, username, password_hash, role FROM app_user WHERE username = :username
                """)
                .param("username", username)
                .query((row, number) -> new AccountPrincipal(row.getLong("id"), row.getString("username"),
                        row.getString("password_hash"), row.getString("role")))
                .optional()
                .orElseThrow(() -> new UsernameNotFoundException("Unknown account"));
    }

    @Bean
    SecurityFilterChain security(HttpSecurity http) throws Exception {
        return http
                .authorizeHttpRequests(auth -> auth
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(HttpMethod.GET, "/", "/index.html", "/styles.css", "/app.js",
                                "/api/session", "/api/shops", "/api/shops/*").permitAll()
                        .requestMatchers(HttpMethod.GET, "/actuator/metrics/yajian.shop.cache.lookups")
                        .hasRole("MERCHANT")
                        .requestMatchers(HttpMethod.POST, "/api/vouchers/*/seckill").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/orders/*").authenticated()
                        .requestMatchers("/api/merchant/**").hasRole("MERCHANT")
                        .anyRequest().denyAll())
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
                .requestCache(cache -> cache.disable())
                .formLogin(login -> login.loginProcessingUrl("/api/session")
                        .successHandler((request, response, authentication) -> response.setStatus(204))
                        .failureHandler((request, response, failure) -> response.setStatus(401))
                        .permitAll())
                .logout(logout -> logout.logoutUrl("/api/session/logout")
                        .logoutSuccessHandler(new HttpStatusReturningLogoutSuccessHandler(HttpStatus.NO_CONTENT))
                        .permitAll())
                .headers(headers -> headers.contentSecurityPolicy(policy -> policy.policyDirectives(
                        "default-src 'self'; base-uri 'self'; frame-ancestors 'none'; form-action 'self'")))
                .build();
    }
}
