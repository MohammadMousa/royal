package com.royal.auth;

import com.royal.audit.AuditLog;
import com.royal.tenant.Organizations;
import com.royal.tenant.TenantContext;
import com.royal.user.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Creates the first admin only while there are no users at all: from ADMIN_USERNAME / ADMIN_PASSWORD when given,
 * otherwise the documented default admin / admin (owner company, SUPER_ADMIN). Change the password after the first
 * sign-in. An existing account is never touched, so restarting, or running several instances, changes nothing.
 */
@Component
public class BootstrapAdmin implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(BootstrapAdmin.class);

    private final UserRepository users;
    private final BCryptPasswordEncoder encoder;
    private final AuditLog audit;
    private final Organizations organizations;
    private final String username;
    private final String password;

    public BootstrapAdmin(UserRepository users, BCryptPasswordEncoder encoder, AuditLog audit,
                          Organizations organizations,
                          @Value("${royal.bootstrap-admin.username}") String username,
                          @Value("${royal.bootstrap-admin.password}") String password) {
        this.users = users;
        this.encoder = encoder;
        this.audit = audit;
        this.organizations = organizations;
        this.username = username.trim();
        this.password = password;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (users.countAll() > 0) return;
        boolean configured = !username.isEmpty() || !password.isEmpty();
        String name = configured ? username : "admin";
        String secret = configured ? password : "admin";
        if (configured && (name.isEmpty() || !PasswordRules.isAcceptable(secret))) {
            log.warn("ADMIN_USERNAME / ADMIN_PASSWORD are set but unusable (password needs 8+ characters). "
                    + "Fix them, or leave both empty to get the default admin account, and restart.");
            return;
        }
        try {
            // The first company is the owner company; its first account runs the platform.
            TenantContext.run(organizations.ownerId(), () -> {
                long id = users.create(name, "Administrator", encoder.encode(secret), Role.SUPER_ADMIN);
                audit.record(null, "FIRST_ADMIN_CREATED", "USER", id);
            });
            log.info("Created the first admin account '{}' in the owner company{}", name,
                    configured ? "" : " with the default password: change it after signing in");
        } catch (org.springframework.dao.DuplicateKeyException e) {
            log.info("Another instance created the first admin account");
        }
    }
}
