package com.royal.auth;

import com.royal.audit.AuditLog;
import com.royal.common.Errors;
import com.royal.common.Text;
import com.royal.subscription.SubscriptionService;
import com.royal.tenant.CompanyResolver;
import com.royal.tenant.Organizations;
import com.royal.tenant.TenantContext;
import com.royal.user.UserRepository;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/**
 * Hotel guests open their own account to book online. The account can do nothing but that: see
 * rooms for their dates, book, and see or cancel their own bookings. Staff accounts are still made
 * only by an admin. Each sign-up counts against the address's sign-in limit, to slow down floods.
 */
@RestController
public class GuestSignUpController {
    public record SignUp(@Size(max = 40) String companyCode, @NotBlank @Size(max = 150) String fullName, @NotBlank @Size(max = 30) String phone,
                         @Email @Size(max = 200) String email,
                         @NotBlank @Size(min = 3, max = 60) @Pattern(regexp = "[A-Za-z0-9._@-]+") String username,
                         @NotBlank @Size(max = 200) String password) {}

    private final UserRepository users;
    private final SessionService sessions;
    private final LoginThrottle throttle;
    private final BCryptPasswordEncoder encoder;
    private final JdbcClient jdbc;
    private final AuditLog audit;
    private final CompanyResolver companies;
    private final Organizations organizations;
    private final SubscriptionService subscriptions;
    private final com.royal.settings.SettingsRepository settings;

    GuestSignUpController(UserRepository users, SessionService sessions, LoginThrottle throttle,
                          BCryptPasswordEncoder encoder, JdbcClient jdbc, AuditLog audit, CompanyResolver companies,
                          Organizations organizations, SubscriptionService subscriptions,
                          com.royal.settings.SettingsRepository settings) {
        this.settings = settings;
        this.companies = companies;
        this.organizations = organizations;
        this.subscriptions = subscriptions;
        this.users = users;
        this.sessions = sessions;
        this.throttle = throttle;
        this.encoder = encoder;
        this.jdbc = jdbc;
        this.audit = audit;
    }

    /** Creates the guest profile and its account together, and signs the guest in. */
    @PublicEndpoint
    @PostMapping("/api/auth/sign-up")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public AuthController.LoginResponse signUp(@Valid @RequestBody SignUp body, HttpServletRequest request) {
        String username = body.username().trim();
        var company = companies.resolve(body.companyCode())
                .orElseThrow(() -> Errors.badRequest("COMPANY_NOT_FOUND", "No hotel has this company code"));
        TenantContext.set(company.id());
        try {
            subscriptions.requireWritable();
            return signUpInCompany(body, username, request, company);
        } finally {
            TenantContext.clear();
        }
    }

    private AuthController.LoginResponse signUpInCompany(SignUp body, String username, HttpServletRequest request,
                                                         Organizations.Company company) {
        throttle.begin(company.id() + ":" + username, request.getRemoteAddr());
        PasswordRules.require(body.password());
        String digits = Text.digits(body.phone());
        if (digits.length() < 5) throw Errors.badRequest("INVALID_PHONE", "Enter a valid phone number");
        String fullName = Text.trim(body.fullName());

        long userId;
        try {
            userId = users.create(username, fullName, encoder.encode(body.password()), Role.GUEST);
        } catch (DuplicateKeyException e) {
            throw Errors.conflict("DUPLICATE_USERNAME", "This username is taken");
        }
        var keys = new org.springframework.jdbc.support.GeneratedKeyHolder();
        jdbc.sql("INSERT INTO guests (organization_id, full_name, phone, phone_digits, email, notes, created_by) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?)")
                .params(company.id(), fullName, Text.trim(body.phone()), digits, Text.optional(body.email()),
                        "Signed up online", userId)
                .update(keys);
        long guestId = keys.getKey().longValue();
        jdbc.sql("UPDATE users SET guest_id = ? WHERE id = ? AND organization_id = ?").params(guestId, userId, company.id()).update();
        audit.record(userId, "GUEST_SIGNED_UP", "GUEST", guestId);
        return new AuthController.LoginResponse(sessions.create(userId),
                AuthController.Profile.of(userId, username, fullName, fullName, fullName, Role.GUEST, company, organizations.isOwner(company.id()), settings.branding(company.id())));
    }
}
