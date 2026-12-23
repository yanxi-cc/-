package com.yajian.life;

import java.io.Serial;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.userdetails.User;

final class AccountPrincipal extends User {
    @Serial
    private static final long serialVersionUID = 1L;

    private final long id;

    AccountPrincipal(long id, String username, String passwordHash, String role) {
        super(username, passwordHash, AuthorityUtils.createAuthorityList("ROLE_" + role));
        this.id = id;
    }

    long id() {
        return id;
    }
}
