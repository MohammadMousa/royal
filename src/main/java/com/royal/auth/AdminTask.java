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
import org.springframework.boot.SpringApplication;
import org.springframework.context.ApplicationContext;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * One-off administration from the command line, used by scripts/admin-create.sh and scripts/admin-reset.sh:
 * {@code --royal.admin-task=create|reset [--royal.admin-company=owner] [--royal.admin-username=admin]}.
 * It uses the same password hashing, users and roles as the app, does its work in one transaction, then exits.
 * The password is never printed. The default password is "admin"; ADMIN_TASK_PASSWORD may name another.
 */
@Component
@Order(100)
public class AdminTask implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(AdminTask.class);

    private final String task;
    private final String company;
    private final String username;
    private final String password;
    private final UserRepository users;
    private final Organizations organizations;
    private final BCryptPasswordEncoder encoder;
    private final JdbcClient jdbc;
    private final AuditLog audit;
    private final TransactionTemplate tx;
    private final ApplicationContext context;

    AdminTask(@Value("${royal.admin-task:}") String task, @Value("${royal.admin-company:owner}") String company,
              @Value("${royal.admin-username:admin}") String username,
              @Value("${royal.admin-task-password:admin}") String password, UserRepository users,
              Organizations organizations, BCryptPasswordEncoder encoder, JdbcClient jdbc, AuditLog audit,
              TransactionTemplate tx, ApplicationContext context) {
        this.task = task.trim();
        this.company = company.trim().toLowerCase();
        this.username = username.trim();
        this.password = password;
        this.users = users;
        this.organizations = organizations;
        this.encoder = encoder;
        this.jdbc = jdbc;
        this.audit = audit;
        this.tx = tx;
        this.context = context;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (task.isEmpty()) return;
        int code = 0;
        try {
            if (!task.equals("create") && !task.equals("reset")) throw new IllegalArgumentException("Task is create or reset");
            tx.executeWithoutResult(s -> work());
        } catch (RuntimeException e) {
            log.error("Admin task failed: {}", e.getMessage());
            code = 1;
        }
        int exit = code;
        System.exit(SpringApplication.exit(context, () -> exit));
    }

    private void work() {
        var org = organizations.findBySlug(company)
                .orElseThrow(() -> new IllegalArgumentException("No company with code '" + company + "'"));
        boolean owner = organizations.isOwner(org.id());
        Role role = owner ? Role.SUPER_ADMIN : Role.ADMIN;
        TenantContext.run(org.id(), () -> {
            var existing = users.findByUsername(username);
            if (existing.isEmpty()) {
                long id = users.create(username, "Administrator", encoder.encode(password), role);
                audit.record(null, "ADMIN_CREATED_BY_SCRIPT", "USER", id);
                log.info("Created {} '{}' in company '{}'", role, username, company);
            } else if (task.equals("reset")) {
                long id = existing.get().id();
                jdbc.sql("UPDATE users SET password_hash = ?, role = ?, active = TRUE WHERE id = ? AND organization_id = ?")
                        .params(encoder.encode(password), role.name(), id, org.id()).update();
                // Anyone signed in as this account is signed out.
                jdbc.sql("DELETE FROM user_sessions WHERE user_id = ?").param(id).update();
                audit.record(null, "ADMIN_RESET_BY_SCRIPT", "USER", id);
                log.info("Reset '{}' in company '{}': password restored, role {}, account active", username, company, role);
            } else {
                log.info("'{}' already exists in company '{}': left as it is", username, company);
            }
        });
    }
}
