package com.royal.subscription;

import com.royal.audit.AuditLog;
import com.royal.auth.*;
import com.royal.common.Errors;
import com.royal.tenant.Organizations;
import com.royal.tenant.TenantContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/** Plans and each company's subscription. Platform admin only, except a company reading its own. */
@RestController
public class SubscriptionController {
    public record Plan(long id, String code, String nameEn, String nameAr, Long monthlyPriceMinor,
                       Long annualPriceMinor, String currency, Integer roomLimit, Integer staffLimit, boolean offered) {}

    public record PlanRequest(@NotBlank @Pattern(regexp = "[a-z0-9-]{2,30}") String code,
                              @NotBlank @Size(max = 80) String nameEn, @Size(max = 80) String nameAr,
                              @Min(0) Long monthlyPriceMinor, @Min(0) Long annualPriceMinor,
                              @NotBlank @Size(min = 3, max = 3) String currency,
                              @Min(1) Integer roomLimit, @Min(1) Integer staffLimit, Boolean offered) {}

    public record Assign(@NotNull Long planId, @NotNull String billing, @Min(1) Integer roomLimit,
                         @Min(1) Integer staffLimit, Boolean cancelled,
                         LocalDate trialEndsOn) {}

    public record PaymentRequest(@NotNull String billing, @NotNull @Min(0) Long amountMinor, @NotBlank String currency,
                                 LocalDate paidOn, @Size(max = 100) String reference, @Size(max = 300) String note,
                                 LocalDate periodStart) {}

    public record Reason(@NotBlank @Size(max = 300) String reason) {}

    public record Payment(long id, long organizationId, String billing, long amountMinor, String currency,
                          LocalDate paidOn, LocalDate periodStart, LocalDate periodEnd, String reference, String note,
                          Long reversesId) {}

    private final JdbcClient jdbc;
    private final SubscriptionService subscriptions;
    private final Organizations organizations;
    private final AuditLog audit;
    private final Clock clock;

    SubscriptionController(JdbcClient jdbc, SubscriptionService subscriptions, Organizations organizations,
                           AuditLog audit, Clock clock) {
        this.jdbc = jdbc;
        this.subscriptions = subscriptions;
        this.organizations = organizations;
        this.audit = audit;
        this.clock = clock;
    }

    /** A company's own subscription, for its managers. */
    @Requires(Permission.MANAGE_SETTINGS)
    @GetMapping("/api/subscription")
    Mine mine() {
        var s = subscriptions.summary();
        var plan = s.planId() == null ? null : plans().stream().filter(p -> p.id() == s.planId()).findFirst().orElse(null);
        return new Mine(s.state(), s.endsOn(), s.graceEndsOn(), s.daysLeft(), s.cancelled(), s.planId(), s.planName(),
                s.billing(), s.roomLimit(), s.staffLimit(), s.rooms(), s.staff(),
                plan == null ? null : plan.monthlyPriceMinor(), plan == null ? null : plan.annualPriceMinor(),
                plan == null ? null : plan.currency(), payments(TenantContext.id()));
    }

    /** The summary, what the current plan costs, and the company's own payment history. */
    public record Mine(SubscriptionService.State state, LocalDate endsOn, LocalDate graceEndsOn, Long daysLeft,
                       boolean cancelled, Long planId, String planName, String billing, Integer roomLimit,
                       Integer staffLimit, long rooms, long staff, Long monthlyPriceMinor, Long annualPriceMinor,
                       String currency, List<Payment> payments) {}

    // ---------- plans ----------

    @Requires(Permission.MANAGE_SUBSCRIPTIONS)
    @GetMapping("/api/platform/plans")
    List<Plan> plans() {
        return jdbc.sql("SELECT id, code, name_en, name_ar, monthly_price_minor, annual_price_minor, currency, "
                        + "room_limit, staff_limit, offered FROM subscription_plans ORDER BY id")
                .query((rs, i) -> new Plan(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        (Long) rs.getObject(5), (Long) rs.getObject(6), rs.getString(7), (Integer) rs.getObject(8),
                        (Integer) rs.getObject(9), rs.getBoolean(10)))
                .list();
    }

    @Requires(Permission.MANAGE_SUBSCRIPTIONS)
    @PostMapping("/api/platform/plans")
    @ResponseStatus(HttpStatus.CREATED)
    Plan createPlan(@RequestAttribute(CurrentUser.ATTRIBUTE) CurrentUser actor, @Valid @RequestBody PlanRequest b) {
        var keys = new org.springframework.jdbc.support.GeneratedKeyHolder();
        try {
            jdbc.sql("INSERT INTO subscription_plans (code, name_en, name_ar, monthly_price_minor, annual_price_minor, "
                            + "currency, room_limit, staff_limit, offered) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)")
                    .params(b.code(), b.nameEn(), b.nameAr(), b.monthlyPriceMinor(), b.annualPriceMinor(),
                            b.currency().toUpperCase(), b.roomLimit(), b.staffLimit(), b.offered() == null || b.offered())
                    .update(keys);
        } catch (org.springframework.dao.DuplicateKeyException e) {
            throw Errors.conflict("PLAN_CODE_TAKEN", "A plan with this code exists");
        }
        audit.record(actor.id(), "PLAN_CREATED", "PLAN", keys.getKey().longValue(), b.code());
        return plan(keys.getKey().longValue());
    }

    /** Editing a plan changes what new subscriptions get; running ones keep their own copy of the limits. */
    @Requires(Permission.MANAGE_SUBSCRIPTIONS)
    @PutMapping("/api/platform/plans/{id}")
    Plan updatePlan(@RequestAttribute(CurrentUser.ATTRIBUTE) CurrentUser actor, @PathVariable long id,
                    @Valid @RequestBody PlanRequest b) {
        plan(id);
        jdbc.sql("UPDATE subscription_plans SET name_en = ?, name_ar = ?, monthly_price_minor = ?, "
                        + "annual_price_minor = ?, currency = ?, room_limit = ?, staff_limit = ?, offered = ? WHERE id = ?")
                .params(b.nameEn(), b.nameAr(), b.monthlyPriceMinor(), b.annualPriceMinor(), b.currency().toUpperCase(),
                        b.roomLimit(), b.staffLimit(), b.offered() == null || b.offered(), id)
                .update();
        audit.record(actor.id(), "PLAN_UPDATED", "PLAN", id);
        return plan(id);
    }

    private Plan plan(long id) {
        return plans().stream().filter(p -> p.id() == id).findFirst().orElseThrow(Errors::notFound);
    }

    // ---------- a company's subscription ----------

    @Requires(Permission.MANAGE_SUBSCRIPTIONS)
    @GetMapping("/api/platform/companies/{id}/subscription")
    java.util.Map<String, Object> one(@PathVariable long id) {
        organizations.findById(id).orElseThrow(Errors::notFound);
        return java.util.Map.of("summary", subscriptions.summary(id), "payments", payments(id));
    }

    @Requires(Permission.MANAGE_SUBSCRIPTIONS)
    @PutMapping("/api/platform/companies/{id}/subscription")
    @Transactional
    public SubscriptionService.Summary assign(@RequestAttribute(CurrentUser.ATTRIBUTE) CurrentUser actor,
                                              @PathVariable long id, @Valid @RequestBody Assign b) {
        requireBillable(id);
        billing(b.billing());
        var plan = plan(b.planId());
        jdbc.sql("UPDATE company_subscriptions SET plan_id = ?, billing = ?, room_limit = ?, staff_limit = ?, "
                        + "cancelled = ? WHERE organization_id = ?")
                .params(plan.id(), b.billing(), b.roomLimit() != null ? b.roomLimit() : plan.roomLimit(),
                        b.staffLimit() != null ? b.staffLimit() : plan.staffLimit(),
                        b.cancelled() != null && b.cancelled(), id)
                .update();
        // Lets the platform admin extend or shorten a trial.
        if (b.trialEndsOn() != null) {
            jdbc.sql("UPDATE company_subscriptions SET trial_ends_on = ? WHERE organization_id = ?")
                    .params(b.trialEndsOn(), id).update();
        }
        TenantContext.run(id, () -> audit.record(actor.id(), "SUBSCRIPTION_ASSIGNED", "COMPANY", id,
                "plan=" + plan.code() + ", billing=" + b.billing()));
        return subscriptions.summary(id);
    }

    @Requires(Permission.MANAGE_SUBSCRIPTIONS)
    @PostMapping("/api/platform/companies/{id}/payments")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public Payment record(@RequestAttribute(CurrentUser.ATTRIBUTE) CurrentUser actor, @PathVariable long id,
                          @Valid @RequestBody PaymentRequest b) {
        requireBillable(id);
        billing(b.billing());
        LocalDate today = LocalDate.now(clock);
        var row = jdbc.sql("SELECT trial_ends_on, paid_until, plan_id FROM company_subscriptions "
                        + "WHERE organization_id = ? FOR UPDATE").param(id)
                .query((rs, i) -> new Object[]{rs.getDate(1), rs.getDate(2), rs.getObject(3)}).optional()
                .orElseThrow(Errors::notFound);
        LocalDate trialEnd = row[0] == null ? null : ((java.sql.Date) row[0]).toLocalDate();
        LocalDate paidUntil = row[1] == null ? null : ((java.sql.Date) row[1]).toLocalDate();
        LocalDate latest = paidUntil == null ? trialEnd : trialEnd == null || paidUntil.isAfter(trialEnd) ? paidUntil : trialEnd;
        // Paying early continues from the end date, so no days are lost; paying late starts today.
        LocalDate start = latest != null && !latest.isBefore(today) ? latest.plusDays(1) : today;
        // Recording a payment that was received earlier: the period starts where the caller says. It may not
        // overlap what is already paid, nor lie in the future. The trial, if still running, ends before it.
        if (b.periodStart() != null) {
            if (b.periodStart().isAfter(today) || paidUntil != null && !b.periodStart().isAfter(paidUntil)) {
                throw Errors.badRequest("INVALID_PERIOD", "The period must start today or earlier, after the paid period");
            }
            start = b.periodStart();
            if (trialEnd != null && !trialEnd.isBefore(start)) {
                jdbc.sql("UPDATE company_subscriptions SET trial_ends_on = ? WHERE organization_id = ?")
                        .params(start.minusDays(1), id).update();
            }
        }
        LocalDate end = ("ANNUAL".equals(b.billing()) ? start.plusYears(1) : start.plusMonths(1)).minusDays(1);
        var keys = new org.springframework.jdbc.support.GeneratedKeyHolder();
        jdbc.sql("INSERT INTO subscription_payments (organization_id, plan_id, billing, amount_minor, currency, paid_on, "
                        + "period_start, period_end, reference, note, previous_paid_until, recorded_by) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")
                .params(id, row[2], b.billing(), b.amountMinor(), b.currency().toUpperCase(),
                        b.paidOn() == null ? (b.periodStart() == null ? today : b.periodStart()) : b.paidOn(), start, end, b.reference(), b.note(), paidUntil, actor.id())
                .update(keys);
        jdbc.sql("UPDATE company_subscriptions SET paid_until = ?, billing = ?, cancelled = FALSE WHERE organization_id = ?")
                .params(end, b.billing(), id).update();
        TenantContext.run(id, () -> audit.record(actor.id(), "SUBSCRIPTION_PAYMENT", "COMPANY", id,
                "%s until %s".formatted(b.billing(), end)));
        return payments(id).stream().filter(p -> p.id() == keys.getKey().longValue()).findFirst().orElseThrow();
    }

    /** Undoes the latest payment only; the original stays on record, with a reversal beside it. */
    @Requires(Permission.MANAGE_SUBSCRIPTIONS)
    @PostMapping("/api/platform/companies/{id}/payments/{paymentId}/reverse")
    @Transactional
    public Payment reverse(@RequestAttribute(CurrentUser.ATTRIBUTE) CurrentUser actor, @PathVariable long id,
                           @PathVariable long paymentId, @Valid @RequestBody Reason body) {
        requireBillable(id);
        var all = payments(id);
        var target = all.stream().filter(p -> p.id() == paymentId).findFirst().orElseThrow(Errors::notFound);
        var last = all.stream().filter(p -> p.reversesId() == null && all.stream().noneMatch(r -> java.util.Objects.equals(r.reversesId(), p.id())))
                .reduce((a, b) -> b).orElseThrow(Errors::notFound);
        if (target.reversesId() != null || last.id() != paymentId) {
            throw Errors.conflict("ONLY_LAST_PAYMENT", "Only the latest payment that is not reversed can be reversed");
        }
        LocalDate previous = jdbc.sql("SELECT previous_paid_until FROM subscription_payments WHERE id = ?").param(paymentId)
                .query((rs, i) -> java.util.Optional.ofNullable(rs.getDate(1)).map(java.sql.Date::toLocalDate)).single()
                .orElse(null);
        var keys = new org.springframework.jdbc.support.GeneratedKeyHolder();
        jdbc.sql("INSERT INTO subscription_payments (organization_id, plan_id, billing, amount_minor, currency, paid_on, "
                        + "period_start, period_end, note, reverses_id, recorded_by) "
                        + "SELECT organization_id, plan_id, billing, -amount_minor, currency, ?, period_start, period_end, ?, id, ? "
                        + "FROM subscription_payments WHERE id = ?")
                .params(LocalDate.now(clock), body.reason(), actor.id(), paymentId).update(keys);
        jdbc.sql("UPDATE company_subscriptions SET paid_until = ? WHERE organization_id = ?").params(previous, id).update();
        TenantContext.run(id, () -> audit.record(actor.id(), "SUBSCRIPTION_PAYMENT_REVERSED", "COMPANY", id));
        return payments(id).stream().filter(p -> p.id() == keys.getKey().longValue()).findFirst().orElseThrow();
    }

    @Requires(Permission.MANAGE_SUBSCRIPTIONS)
    @PostMapping("/api/platform/companies/{id}/suspend")
    SubscriptionService.Summary suspend(@RequestAttribute(CurrentUser.ATTRIBUTE) CurrentUser actor,
                                        @PathVariable long id, @Valid @RequestBody Reason body) {
        requireBillable(id);
        jdbc.sql("UPDATE company_subscriptions SET suspended = TRUE, suspended_reason = ? WHERE organization_id = ?")
                .params(body.reason(), id).update();
        TenantContext.run(id, () -> audit.record(actor.id(), "COMPANY_SUSPENDED", "COMPANY", id));
        return subscriptions.summary(id);
    }

    @Requires(Permission.MANAGE_SUBSCRIPTIONS)
    @PostMapping("/api/platform/companies/{id}/resume")
    SubscriptionService.Summary resume(@RequestAttribute(CurrentUser.ATTRIBUTE) CurrentUser actor, @PathVariable long id) {
        requireBillable(id);
        jdbc.sql("UPDATE company_subscriptions SET suspended = FALSE, suspended_reason = NULL WHERE organization_id = ?")
                .param(id).update();
        TenantContext.run(id, () -> audit.record(actor.id(), "COMPANY_RESUMED", "COMPANY", id));
        return subscriptions.summary(id);
    }

    private List<Payment> payments(long organizationId) {
        return jdbc.sql("SELECT id, organization_id, billing, amount_minor, currency, paid_on, period_start, period_end, "
                        + "reference, note, reverses_id FROM subscription_payments WHERE organization_id = ? ORDER BY id")
                .param(organizationId)
                .query((rs, i) -> new Payment(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getLong(4),
                        rs.getString(5), rs.getObject(6, LocalDate.class), rs.getObject(7, LocalDate.class),
                        rs.getObject(8, LocalDate.class), rs.getString(9), rs.getString(10), (Long) rs.getObject(11)))
                .list();
    }

    /** The owner company is never charged and has no subscription to change. */
    private void requireBillable(long id) {
        organizations.findById(id).orElseThrow(Errors::notFound);
        if (organizations.isOwner(id)) {
            throw Errors.conflict("OWNER_COMPANY", "The owner company has no subscription");
        }
    }

    private static void billing(String value) {
        if (!"MONTHLY".equals(value) && !"ANNUAL".equals(value)) {
            throw Errors.badRequest("INVALID_BILLING", "Billing is MONTHLY or ANNUAL");
        }
    }
}
