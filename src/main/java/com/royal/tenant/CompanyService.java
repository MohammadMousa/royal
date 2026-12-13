package com.royal.tenant;

import com.royal.audit.AuditLog;
import com.royal.auth.PasswordRules;
import com.royal.auth.Role;
import com.royal.common.Errors;
import com.royal.subscription.SubscriptionService;
import com.royal.user.UserRepository;
import java.text.Normalizer;
import java.util.Currency;
import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Creates a company with its settings, its first manager and its trial, all or nothing. */
@Service
public class CompanyService {
    public record NewCompany(String companyCode, String nameEn, String nameAr, String currency, String timeZone,
                             String adminUsername, String adminFullName, String adminPassword) {}

    public record Created(long organizationId, String companyCode, long adminUserId) {}

    private static final Pattern CODE = Pattern.compile("[a-z0-9][a-z0-9-]{1,38}[a-z0-9]");

    private final Organizations organizations;
    private final UserRepository users;
    private final JdbcClient jdbc;
    private final BCryptPasswordEncoder encoder;
    private final SubscriptionService subscriptions;
    private final AuditLog audit;

    public CompanyService(Organizations organizations, UserRepository users, JdbcClient jdbc,
                          BCryptPasswordEncoder encoder, SubscriptionService subscriptions, AuditLog audit) {
        this.organizations = organizations;
        this.users = users;
        this.jdbc = jdbc;
        this.encoder = encoder;
        this.subscriptions = subscriptions;
        this.audit = audit;
    }

    @Transactional
    public Created create(NewCompany c, Long actorUserId) {
        String code = c.companyCode() == null || c.companyCode().isBlank() ? slug(c.nameEn()) : c.companyCode().trim().toLowerCase(Locale.ROOT);
        if (!CODE.matcher(code).matches() || code.equals("owner") && organizations.ownerId() != 0) {
            throw Errors.badRequest("INVALID_COMPANY_CODE", "Use 3 to 40 letters, digits or hyphens");
        }
        String currency = c.currency() == null || c.currency().isBlank() ? "SAR" : c.currency().trim().toUpperCase(Locale.ROOT);
        try {
            Currency.getInstance(currency);
        } catch (IllegalArgumentException e) {
            throw Errors.badRequest("INVALID_CURRENCY", "Unknown currency code");
        }
        String zone = c.timeZone() == null || c.timeZone().isBlank() ? "Asia/Riyadh" : c.timeZone().trim();
        if (!java.time.ZoneId.getAvailableZoneIds().contains(zone)) {
            throw Errors.badRequest("INVALID_TIME_ZONE", "Unknown time zone");
        }
        PasswordRules.require(c.adminPassword());

        long id;
        try {
            id = organizations.create(code, c.nameEn().trim(), c.nameAr() == null || c.nameAr().isBlank() ? null : c.nameAr().trim());
        } catch (DuplicateKeyException e) {
            throw Errors.conflict("COMPANY_CODE_TAKEN", "This company code is taken");
        }
        jdbc.sql("INSERT INTO hotel_settings (organization_id, hotel_name_en, hotel_name_ar, currency_code, time_zone) "
                        + "VALUES (?, ?, ?, ?, ?)")
                .params(id, c.nameEn().trim(), c.nameAr() == null || c.nameAr().isBlank() ? null : c.nameAr().trim(),
                        currency, zone)
                .update();
        long[] adminId = new long[1];
        TenantContext.run(id, () -> {
            try {
                adminId[0] = users.create(c.adminUsername().trim(),
                        c.adminFullName() == null || c.adminFullName().isBlank() ? "Manager" : c.adminFullName().trim(),
                        encoder.encode(c.adminPassword()), Role.ADMIN);
            } catch (DuplicateKeyException e) {
                throw Errors.conflict("DUPLICATE_USERNAME", "This username is taken");
            }
            audit.record(adminId[0], "COMPANY_CREATED", "COMPANY", id, "code=" + code);
        });
        subscriptions.startTrial(id, subscriptions.trialPlanId());
        return new Created(id, code, adminId[0]);
    }

    private static String slug(String name) {
        String ascii = Normalizer.normalize(name == null ? "" : name, Normalizer.Form.NFD)
                .replaceAll("[^\\p{ASCII}]", "").toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-")
                .replaceAll("^-+|-+$", "");
        // An Arabic-only name has no ASCII letters: give it a random code the owner can read back.
        return ascii.length() >= 3 ? ascii.substring(0, Math.min(ascii.length(), 40))
                : "hotel-" + java.util.UUID.randomUUID().toString().substring(0, 8);
    }
}
