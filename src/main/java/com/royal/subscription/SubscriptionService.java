package com.royal.subscription;

import com.royal.common.ApiException;
import com.royal.tenant.Organizations;
import com.royal.tenant.TenantContext;
import java.time.Clock;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * What a company may do under its plan. The state is worked out from dates when asked, so no job has to run.
 * The owner company is exempt: no limits and no expiry.
 */
@Service
public class SubscriptionService {
    public enum State { EXEMPT, TRIAL, ACTIVE, GRACE, RESTRICTED, SUSPENDED }

    public record Summary(State state, LocalDate endsOn, LocalDate graceEndsOn, Long daysLeft, boolean cancelled,
                          Long planId, String planName, String billing, Integer roomLimit, Integer staffLimit,
                          long rooms, long staff) {}

    private final JdbcClient jdbc;
    private final Organizations organizations;
    private final Clock clock;
    private final boolean enforced;
    private final int trialDays;
    private final int graceDays;

    public SubscriptionService(JdbcClient jdbc, Organizations organizations, Clock clock,
                               @Value("${royal.subscriptions.enabled:true}") boolean enforced,
                               @Value("${royal.subscriptions.trial-days:14}") int trialDays,
                               @Value("${royal.subscriptions.grace-days:7}") int graceDays) {
        this.jdbc = jdbc;
        this.organizations = organizations;
        this.clock = clock;
        this.enforced = enforced;
        this.trialDays = trialDays;
        this.graceDays = graceDays;
    }

    public boolean enforced() { return enforced; }
    public int trialDays() { return trialDays; }

    private record Row(Long planId, String planName, String billing, LocalDate trialEndsOn, LocalDate paidUntil,
                       Integer roomLimit, Integer staffLimit, boolean cancelled, boolean suspended) {}

    private Optional<Row> row(long orgId) {
        return jdbc.sql("SELECT s.plan_id, p.name_en, s.billing, s.trial_ends_on, s.paid_until, s.room_limit, "
                        + "s.staff_limit, s.cancelled, s.suspended FROM company_subscriptions s "
                        + "LEFT JOIN subscription_plans p ON p.id = s.plan_id WHERE s.organization_id = ?")
                .param(orgId)
                .query((rs, i) -> new Row((Long) rs.getObject("plan_id"), rs.getString("name_en"),
                        rs.getString("billing"), date(rs, "trial_ends_on"), date(rs, "paid_until"),
                        (Integer) rs.getObject("room_limit"), (Integer) rs.getObject("staff_limit"),
                        rs.getBoolean("cancelled"), rs.getBoolean("suspended")))
                .optional();
    }

    private static LocalDate date(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
        var d = rs.getDate(column);
        return d == null ? null : d.toLocalDate();
    }

    public Summary summary(long orgId) {
        long rooms = jdbc.sql("SELECT COUNT(*) FROM rooms WHERE organization_id = ? AND active").param(orgId)
                .query(Long.class).single();
        long staff = jdbc.sql("SELECT COUNT(*) FROM users WHERE organization_id = ? AND active AND role <> 'GUEST'")
                .param(orgId).query(Long.class).single();
        if (!enforced || organizations.isOwner(orgId)) {
            return new Summary(State.EXEMPT, null, null, null, false, null, null, null, null, null, rooms, staff);
        }
        Row r = row(orgId).orElse(null);
        if (r == null) { // A company with no subscription row has nothing to run on.
            return new Summary(State.RESTRICTED, null, null, null, false, null, null, null, 0, 0, rooms, staff);
        }
        LocalDate today = LocalDate.now(clock);
        LocalDate end = r.paidUntil() != null && (r.trialEndsOn() == null || r.paidUntil().isAfter(r.trialEndsOn()))
                ? r.paidUntil() : r.trialEndsOn();
        State state;
        LocalDate graceEnd = end == null ? null : end.plusDays(graceDays);
        if (r.suspended()) state = State.SUSPENDED;
        else if (end == null) state = State.RESTRICTED;
        else if (!today.isAfter(end)) state = r.paidUntil() != null && end.equals(r.paidUntil()) ? State.ACTIVE : State.TRIAL;
        else if (!today.isAfter(graceEnd)) state = State.GRACE;
        else state = State.RESTRICTED;
        Long daysLeft = end == null ? null : ChronoUnit.DAYS.between(today, end);
        return new Summary(state, end, graceEnd, daysLeft, r.cancelled(), r.planId(), r.planName(), r.billing(),
                r.roomLimit(), r.staffLimit(), rooms, staff);
    }

    public Summary summary() { return summary(TenantContext.id()); }

    /** Starts the trial for a new company, on the trial plan's limits. */
    public void startTrial(long orgId, long planId) {
        var plan = jdbc.sql("SELECT room_limit, staff_limit FROM subscription_plans WHERE id = ?").param(planId)
                .query((rs, i) -> new Integer[]{(Integer) rs.getObject(1), (Integer) rs.getObject(2)}).single();
        jdbc.sql("INSERT INTO company_subscriptions (organization_id, plan_id, trial_ends_on, room_limit, staff_limit) "
                        + "VALUES (?, ?, ?, ?, ?)")
                .params(orgId, planId, LocalDate.now(clock).plusDays(trialDays), plan[0], plan[1]).update();
    }

    /** Plan used for new companies' trials: the Business plan. */
    public long trialPlanId() {
        return jdbc.sql("SELECT id FROM subscription_plans WHERE code = 'business'").query(Long.class).single();
    }

    /** Refuses every change while the platform has suspended the company. Reading stays possible. */
    public void requireWritable() {
        if (summary().state() == State.SUSPENDED) {
            throw new ApiException(HttpStatus.FORBIDDEN, "SUBSCRIPTION_SUSPENDED", "This company is suspended");
        }
    }

    public void requireRoomForRoom() {
        var s = summary();
        refuseGrowthIfRestricted(s);
        if (s.roomLimit() != null && s.rooms() >= s.roomLimit()) {
            throw new ApiException(HttpStatus.CONFLICT, "PLAN_LIMIT_REACHED", "The plan allows " + s.roomLimit() + " rooms");
        }
    }

    public void requireRoomForStaff() {
        var s = summary();
        refuseGrowthIfRestricted(s);
        if (s.staffLimit() != null && s.staff() >= s.staffLimit()) {
            throw new ApiException(HttpStatus.CONFLICT, "PLAN_LIMIT_REACHED", "The plan allows " + s.staffLimit() + " staff accounts");
        }
    }

    private static void refuseGrowthIfRestricted(Summary s) {
        if (s.state() == State.RESTRICTED) {
            throw new ApiException(HttpStatus.FORBIDDEN, "SUBSCRIPTION_RESTRICTED", "The subscription has ended: renew to add more");
        }
    }
}
