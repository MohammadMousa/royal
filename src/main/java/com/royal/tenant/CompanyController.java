package com.royal.tenant;

import com.royal.audit.AuditLog;
import com.royal.auth.*;
import com.royal.common.Errors;
import com.royal.subscription.SubscriptionService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

/**
 * Companies (tenants). The platform admin (SUPER_ADMIN, owner company) creates and switches them off.
 * Anyone may also register a new company when self-registration is on; it starts on a trial.
 */
@RestController
public class CompanyController {
    public record Register(@Size(max = 40) String companyCode, @NotBlank @Size(max = 150) String nameEn,
                           @Size(max = 150) String nameAr, @Size(max = 3) String currency,
                           @Size(max = 60) String timeZone,
                           @NotBlank @Size(min = 3, max = 60) @Pattern(regexp = "[A-Za-z0-9._-]+") String adminUsername,
                           @Size(max = 150) String adminFullName, @NotBlank @Size(max = 200) String adminPassword) {}

    public record Active(@NotNull Boolean active) {}

    public record Row(long id, String companyCode, String nameEn, String nameAr, boolean active, boolean owner,
                      SubscriptionService.Summary subscription, java.time.Instant createdAt) {}

    private final Organizations organizations;
    private final CompanyService companies;
    private final SubscriptionService subscriptions;
    private final LoginThrottle throttle;
    private final AuditLog audit;
    private final boolean selfRegistration;

    CompanyController(Organizations organizations, CompanyService companies, SubscriptionService subscriptions,
                      LoginThrottle throttle, AuditLog audit,
                      @Value("${royal.self-registration:true}") boolean selfRegistration) {
        this.organizations = organizations;
        this.companies = companies;
        this.subscriptions = subscriptions;
        this.throttle = throttle;
        this.audit = audit;
        this.selfRegistration = selfRegistration;
    }

    /** Public: tells the sign-in page whether to offer "Register your hotel". */
    @PublicEndpoint
    @GetMapping("/api/companies/registration")
    java.util.Map<String, Object> registrationOpen() {
        return java.util.Map.of("open", selfRegistration, "trialDays", subscriptions.trialDays());
    }

    @PublicEndpoint
    @PostMapping("/api/companies/register")
    @ResponseStatus(HttpStatus.CREATED)
    CompanyService.Created register(@Valid @RequestBody Register body, HttpServletRequest request) {
        if (!selfRegistration) throw com.royal.common.ApiException.forbidden();
        // Each registration counts against the address's limit, to slow down floods of companies.
        throttle.begin("register:" + request.getRemoteAddr(), request.getRemoteAddr());
        var created = companies.create(toNew(body), null);
        return created;
    }

    @Requires(Permission.MANAGE_COMPANIES)
    @GetMapping("/api/platform/companies")
    List<Row> list() {
        return organizations.findAll().stream().map(this::row).toList();
    }

    @Requires(Permission.MANAGE_COMPANIES)
    @PostMapping("/api/platform/companies")
    @ResponseStatus(HttpStatus.CREATED)
    CompanyService.Created create(@RequestAttribute(CurrentUser.ATTRIBUTE) CurrentUser actor,
                                  @Valid @RequestBody Register body) {
        return companies.create(toNew(body), actor.id());
    }

    @Requires(Permission.MANAGE_COMPANIES)
    @PatchMapping("/api/platform/companies/{id}")
    Row setActive(@RequestAttribute(CurrentUser.ATTRIBUTE) CurrentUser actor, @PathVariable long id,
                  @Valid @RequestBody Active body) {
        var company = organizations.findById(id).orElseThrow(Errors::notFound);
        if (organizations.isOwner(id) && !body.active()) {
            throw Errors.conflict("OWNER_COMPANY", "The owner company cannot be switched off");
        }
        organizations.setActive(id, body.active());
        // The audit trail of the company that was changed, written by the platform admin.
        TenantContext.run(id, () -> audit.record(actor.id(), body.active() ? "COMPANY_ENABLED" : "COMPANY_DISABLED",
                "COMPANY", id));
        return row(organizations.findById(id).orElseThrow(Errors::notFound));
    }

    private Row row(Organizations.Company c) {
        return new Row(c.id(), c.slug(), c.nameEn(), c.nameAr(), c.active(), organizations.isOwner(c.id()),
                subscriptions.summary(c.id()), c.createdAt());
    }

    private static CompanyService.NewCompany toNew(Register b) {
        return new CompanyService.NewCompany(b.companyCode(), b.nameEn(), b.nameAr(), b.currency(), b.timeZone(),
                b.adminUsername(), b.adminFullName(), b.adminPassword());
    }
}
