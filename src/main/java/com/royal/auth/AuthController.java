package com.royal.auth;

import com.royal.audit.AuditLog;
import com.royal.common.ApiException;
import com.royal.tenant.CompanyResolver;
import com.royal.settings.SettingsRepository;
import com.royal.tenant.Organizations;
import com.royal.tenant.TenantContext;
import com.royal.user.UserRepository;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/auth")
public class AuthController {
    public record LoginRequest(@Size(max = 40) String companyCode, @NotBlank @Size(max = 60) String username,
                               @NotBlank @Size(max = 200) String password) {}
    public record PasswordChange(@NotBlank @Size(max = 200) String currentPassword,
                                 @NotBlank @Size(max = 200) String newPassword) {}
    public record Profile(long id, String username, String fullName, String fullNameEn, String fullNameAr, Role role, Set<Permission> permissions,
                          long organizationId, String companyCode, String companyName, String companyNameAr, String logoUrl, String accentColor, String themeKey, String navLayout, boolean ownerCompany) {
        static Profile of(long id, String username, String fullName, String fullNameEn, String fullNameAr, Role role,
                          Organizations.Company company, boolean owner, SettingsRepository.Branding brand) {
            return new Profile(id, username, fullName, fullNameEn, fullNameAr, role, role.permissions(), company.id(), company.slug(),
                    company.nameEn(), company.nameAr(), brand.logoUrl(), brand.accentColor(), brand.themeKey(), brand.navLayout(), owner);
        }
    }
    public record LoginResponse(String token, Profile user) {}

    private final UserRepository users;
    private final SessionService sessions;
    private final LoginThrottle throttle;
    private final BCryptPasswordEncoder encoder;
    private final AuditLog audit;
    private final CompanyResolver companies;
    private final Organizations organizations;
    private final SettingsRepository settings;
    /** Checked when the username is unknown, so both failures take about as long. */
    private final String dummyHash;

    public AuthController(UserRepository users, SessionService sessions, LoginThrottle throttle,
                          BCryptPasswordEncoder encoder, AuditLog audit, CompanyResolver companies,
                          Organizations organizations, SettingsRepository settings) {
        this.settings = settings;
        this.companies = companies;
        this.organizations = organizations;
        this.users = users;
        this.sessions = sessions;
        this.throttle = throttle;
        this.encoder = encoder;
        this.audit = audit;
        this.dummyHash = encoder.encode(UUID.randomUUID().toString());
    }

    @PublicEndpoint
    @PostMapping("/login")
    LoginResponse login(@Valid @RequestBody LoginRequest body, HttpServletRequest request) {
        String username = body.username().trim();
        String ip = request.getRemoteAddr();
        var company = companies.resolve(body.companyCode());
        // Counted per company and name, so one company's lock-out cannot be used against another's user.
        String throttleKey = (company.isPresent() ? company.get().id() : 0) + ":" + username;
        throttle.begin(throttleKey, ip);

        // An unknown or switched-off company is answered exactly like a wrong password.
        var user = company.flatMap(c -> {
            TenantContext.set(c.id());
            try {
                return users.findByUsername(username);
            } finally {
                TenantContext.clear();
            }
        });
        boolean matches = PasswordRules.fitsBcrypt(body.password())
                && encoder.matches(body.password(), user.map(UserRepository.Credentials::passwordHash).orElse(dummyHash));
        if (!matches || user.isEmpty() || !user.get().active()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "Wrong username or password");
        }
        throttle.succeeded(throttleKey, ip);
        var found = user.get();
        return new LoginResponse(sessions.create(found.id()),
                Profile.of(found.id(), found.username(), found.fullName(), found.fullNameEn(), found.fullNameAr(), found.role(), company.get(),
                        organizations.isOwner(company.get().id()), settings.branding(company.get().id())));
    }

    @SignedIn
    @GetMapping("/me")
    Profile me(@RequestAttribute(CurrentUser.ATTRIBUTE) CurrentUser user) {
        var company = organizations.findById(user.organizationId()).orElseThrow(ApiException::unauthorized);
        return Profile.of(user.id(), user.username(), user.fullName(), user.fullNameEn(), user.fullNameAr(), user.role(), company,
                organizations.isOwner(company.id()), settings.branding(company.id()));
    }

    @SignedIn
    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void logout(@RequestAttribute(CurrentUser.ATTRIBUTE) CurrentUser user) {
        sessions.end(user.tokenHash());
    }

    @SignedIn
    @PostMapping("/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    public void changePassword(@RequestAttribute(CurrentUser.ATTRIBUTE) CurrentUser user,
                               @Valid @RequestBody PasswordChange body, HttpServletRequest request) {
        // A stolen session must not allow unlimited guessing of the current password.
        throttle.begin(user.organizationId() + ":" + user.username(), request.getRemoteAddr());
        var credentials = users.findByUsername(user.username()).orElseThrow(ApiException::unauthorized);
        if (!PasswordRules.fitsBcrypt(body.currentPassword())
                || !encoder.matches(body.currentPassword(), credentials.passwordHash())) {
            // Not 401: the session is fine, so the dashboard must not sign the user out.
            throw new ApiException(HttpStatus.BAD_REQUEST, "WRONG_CURRENT_PASSWORD", "Current password is wrong");
        }
        throttle.succeeded(user.organizationId() + ":" + user.username(), request.getRemoteAddr());
        PasswordRules.require(body.newPassword());
        users.updatePassword(user.id(), encoder.encode(body.newPassword()));
        sessions.endOthers(user.id(), user.tokenHash());
        audit.record(user.id(), "PASSWORD_CHANGED", "USER", user.id());
    }
}
