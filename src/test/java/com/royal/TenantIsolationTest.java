package com.royal;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpRequest;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Two hotels on one server must never see or change each other's data. */
class TenantIsolationTest extends IntegrationTest {
    private final LocalDate today = LocalDate.now(ZoneId.of("Asia/Riyadh"));
    private String alpha;
    private String beta;
    private long alphaRoom;
    private long alphaGuest;
    private long alphaReservation;

    @BeforeEach
    void twoHotels() throws Exception {
        register("alpha", "Alpha Hotel", "manager");
        register("beta", "Beta Hotel", "manager"); // the same username in both
        alpha = companyToken("alpha", "manager");
        beta = companyToken("beta", "manager");

        long type = id(post("/api/room-types", Map.of("nameEn", "Double"), alpha));
        alphaRoom = id(post("/api/rooms", Map.of("roomNumber", "101", "roomTypeId", type, "capacity", 2,
                "defaultPriceMinor", 25000, "currencyCode", "SAR"), alpha));
        alphaGuest = id(post("/api/guests", Map.of("fullName", "Lina Haddad", "phone", "0501234567"), alpha));
        alphaReservation = id(post("/api/reservations", Map.of("guestId", alphaGuest, "roomId", alphaRoom,
                "checkIn", today.plusDays(1).toString(), "checkOut", today.plusDays(3).toString(),
                "nightlyRateMinor", 25000, "currencyCode", "SAR"), alpha));
    }

    // ---------- data ----------

    @Test
    void aCompanyDoesNotSeeAnotherCompanysRecords() throws Exception {
        for (String list : new String[] {"/api/rooms", "/api/room-types", "/api/guests?q=", "/api/reservations",
                "/api/payments", "/api/users"}) {
            var reply = get(list, beta);
            assertThat(reply.status()).as(list).isEqualTo(200);
            assertThat(reply.raw()).as(list).doesNotContain("Lina").doesNotContain("101").doesNotContain("Double");
        }
        assertThat(get("/api/guests", beta).body().path("total").asInt()).isZero();
        assertThat(get("/api/reservations", beta).body().path("total").asInt()).isZero();
        // The same people as seen by their own company.
        assertThat(get("/api/guests", alpha).body().path("total").asInt()).isEqualTo(1);
    }

    @Test
    void recordsOfAnotherCompanyCannotBeReadOrChangedById() throws Exception {
        assertThat(get("/api/guests/" + alphaGuest, beta).status()).isEqualTo(404);
        assertThat(get("/api/reservations/" + alphaReservation, beta).status()).isEqualTo(404);
        assertThat(put("/api/guests/" + alphaGuest,
                Map.of("fullName", "Hacked", "phone", "0501234567", "version", 0), beta).status()).isEqualTo(404);
        assertThat(post("/api/reservations/" + alphaReservation + "/cancel", Map.of("reason", "x", "version", 0), beta)
                .status()).isIn(404, 400);
        assertThat(post("/api/rooms/" + alphaRoom + "/status", Map.of("status", "DIRTY", "version", 0), beta)
                .status()).isEqualTo(404);
        assertThat(jdbc.sql("SELECT full_name FROM guests WHERE id = ?").param(alphaGuest).query(String.class).single())
                .isEqualTo("Lina Haddad");
        assertThat(jdbc.sql("SELECT status FROM reservations WHERE id = ?").param(alphaReservation)
                .query(String.class).single()).isEqualTo("RESERVED");
    }

    @Test
    void aBookingCannotUseAnotherCompanysGuestOrRoom() throws Exception {
        long type = id(post("/api/room-types", Map.of("nameEn", "Single"), beta));
        long betaRoom = id(post("/api/rooms", Map.of("roomNumber", "101", "roomTypeId", type, "capacity", 1,
                "defaultPriceMinor", 10000, "currencyCode", "SAR"), beta)); // same number as Alpha's: allowed
        long betaGuest = id(post("/api/guests", Map.of("fullName", "Omar", "phone", "0551234567"), beta));
        assertThat(book(beta, alphaGuest, betaRoom).status()).isEqualTo(400);
        assertThat(book(beta, betaGuest, alphaRoom).status()).isIn(400, 404);
        assertThat(book(beta, betaGuest, betaRoom).status()).isEqualTo(201);
        // A room type of another company cannot be used for a new room either.
        assertThat(post("/api/rooms", Map.of("roomNumber", "7", "roomTypeId", jdbc.sql(
                "SELECT id FROM room_types WHERE organization_id = (SELECT id FROM organizations WHERE slug = 'alpha')")
                .query(Long.class).single(), "capacity", 1, "defaultPriceMinor", 1, "currencyCode", "SAR"), beta)
                .status()).isEqualTo(400);
    }

    @Test
    void reportsAndTheDashboardCountOnlyTheirOwnCompany() throws Exception {
        var alphaDash = get("/api/dashboard", alpha);
        var betaDash = get("/api/dashboard", beta);
        assertThat(alphaDash.status()).isEqualTo(200);
        assertThat(alphaDash.raw()).contains("Lina");
        assertThat(betaDash.raw()).doesNotContain("Lina");
    }

    // ---------- sign-in ----------

    @Test
    void sameUsernameInTwoCompaniesSignsInToTheRightOne() throws Exception {
        var a = get("/api/auth/me", alpha);
        var b = get("/api/auth/me", beta);
        assertThat(a.body().path("companyCode").asString()).isEqualTo("alpha");
        assertThat(b.body().path("companyCode").asString()).isEqualTo("beta");
        assertThat(a.body().path("ownerCompany").asBoolean()).isFalse();
    }

    @Test
    void severalCompaniesNeedACompanyCodeAndWrongOnesLookLikeBadPasswords() throws Exception {
        var none = post("/api/auth/login", Map.of("username", "manager", "password", STAFF_PASSWORD), null);
        assertThat(none.status()).isEqualTo(400);
        assertThat(none.code()).isEqualTo("COMPANY_REQUIRED");
        var wrongCode = post("/api/auth/login", Map.of("companyCode", "nope", "username", "manager",
                "password", STAFF_PASSWORD), null);
        var wrongPassword = post("/api/auth/login", Map.of("companyCode", "alpha", "username", "manager",
                "password", "wrong-password"), null);
        assertThat(wrongCode.status()).isEqualTo(401);
        assertThat(wrongCode.raw()).isEqualTo(wrongPassword.raw());
        // The platform admin signs in to the owner company by its code.
        assertThat(post("/api/auth/login", Map.of("companyCode", "owner", "username", "admin",
                "password", ADMIN_PASSWORD), null).status()).isEqualTo(200);
        // A company's user cannot sign in through another company's code.
        assertThat(post("/api/auth/login", Map.of("companyCode", "beta", "username", "admin",
                "password", ADMIN_PASSWORD), null).status()).isEqualTo(401);
    }

    @Test
    void aSwitchedOffCompanyCannotSignInAndItsSessionsEnd() throws Exception {
        String owner = ownerToken();
        long alphaId = companyId("alpha");
        assertThat(patch("/api/platform/companies/" + alphaId, Map.of("active", false), owner).status()).isEqualTo(200);
        assertThat(get("/api/auth/me", alpha).status()).isEqualTo(401);
        assertThat(post("/api/auth/login", Map.of("companyCode", "alpha", "username", "manager",
                "password", STAFF_PASSWORD), null).status()).isEqualTo(401);
        assertThat(get("/api/auth/me", beta).status()).isEqualTo(200);
        assertThat(patch("/api/platform/companies/1", Map.of("active", false), owner).status()).isEqualTo(409);
    }

    // ---------- platform authority ----------

    @Test
    void onlyThePlatformAdminManagesCompaniesPlansAndSupportAccess() throws Exception {
        assertThat(get("/api/platform/companies", alpha).status()).isEqualTo(403);
        assertThat(get("/api/platform/plans", alpha).status()).isEqualTo(403);
        assertThat(post("/api/platform/companies", registration("gamma", "Gamma", "m"), alpha).status()).isEqualTo(403);
        // The owner company's ordinary manager is not a platform admin either.
        String ownerManager = staff("owner-manager", com.royal.auth.Role.ADMIN);
        assertThat(get("/api/platform/companies", ownerManager).status()).isEqualTo(403);
        // Nobody below the platform admin may name another company.
        assertThat(send(request("/api/rooms", alpha).header("X-Organization-Id", "1").GET()).status()).isEqualTo(403);
        // A company manager cannot create a platform admin.
        long userId = id(post("/api/users", Map.of("username", "clerk", "fullName", "Clerk", "role", "VIEWER",
                "password", STAFF_PASSWORD), alpha));
        assertThat(put("/api/users/" + userId, Map.of("fullName", "Clerk", "role", "SUPER_ADMIN", "active", true), alpha)
                .status()).isEqualTo(403);
        assertThat(post("/api/users", Map.of("username", "boss", "fullName", "Boss", "role", "SUPER_ADMIN",
                "password", STAFF_PASSWORD), alpha).status()).isEqualTo(403);
    }

    @Test
    void thePlatformAdminCanSupportACompanyThroughTheHeader() throws Exception {
        String owner = ownerToken();
        long alphaId = companyId("alpha");
        var seen = send(request("/api/guests", owner).header("X-Organization-Id", String.valueOf(alphaId)).GET());
        assertThat(seen.body().path("total").asInt()).isEqualTo(1);
        // Without the header the platform admin sees only the owner company's own data.
        assertThat(get("/api/guests", owner).body().path("total").asInt()).isZero();
        assertThat(send(request("/api/rooms", owner).header("X-Organization-Id", "99999").GET()).status()).isEqualTo(404);
    }

    // ---------- subscriptions ----------

    @Test
    void theOwnerCompanyIsNeverRestricted() throws Exception {
        String owner = ownerToken();
        var mine = get("/api/subscription", owner);
        assertThat(mine.body().path("state").asString()).isEqualTo("EXEMPT");
        assertThat(mine.body().path("roomLimit").isNull()).isTrue();
        assertThat(post("/api/platform/companies/1/payments", Map.of("billing", "MONTHLY", "amountMinor", 1,
                "currency", "SAR"), owner).status()).isEqualTo(409);
    }

    @Test
    void aNewCompanyStartsATrialWithThePlanLimits() throws Exception {
        var mine = get("/api/subscription", alpha);
        assertThat(mine.body().path("state").asString()).isEqualTo("TRIAL");
        assertThat(mine.body().path("planName").asString()).isEqualTo("Business");
        assertThat(mine.body().path("roomLimit").asInt()).isEqualTo(40);
        assertThat(mine.body().path("rooms").asInt()).isEqualTo(1);
        // The tenant's own tab: what the plan costs and its own payment history (none yet, never another company's).
        assertThat(mine.body().path("monthlyPriceMinor").asLong()).isEqualTo(59900);
        assertThat(mine.body().path("currency").asString()).isEqualTo("SAR");
        assertThat(mine.body().path("payments").isArray()).isTrue();
        assertThat(mine.body().path("payments").size()).isZero();
        String owner = ownerToken();
        assertThat(post("/api/platform/companies/" + companyId("beta") + "/payments", Map.of("billing", "MONTHLY",
                "amountMinor", 59900, "currency", "SAR"), owner).status()).isEqualTo(201);
        assertThat(get("/api/subscription", alpha).body().path("payments").size()).isZero();
        assertThat(get("/api/subscription", beta).body().path("payments").size()).isEqualTo(1);
    }

    @Test
    void planLimitsStopGrowthAndCanBeLiftedByTheOwner() throws Exception {
        String owner = ownerToken();
        long alphaId = companyId("alpha");
        long starter = planId("starter");
        var assigned = put("/api/platform/companies/" + alphaId + "/subscription",
                Map.of("planId", starter, "billing", "MONTHLY", "roomLimit", 1), owner);
        assertThat(assigned.status()).as(assigned.raw()).isEqualTo(200);
        long type = jdbc.sql("SELECT id FROM room_types WHERE organization_id = ?").param(alphaId).query(Long.class).single();
        var second = post("/api/rooms", Map.of("roomNumber", "102", "roomTypeId", type, "capacity", 2,
                "defaultPriceMinor", 25000, "currencyCode", "SAR"), alpha);
        assertThat(second.status()).isEqualTo(409);
        assertThat(second.code()).isEqualTo("PLAN_LIMIT_REACHED");
        // Another company is not held back by it.
        assertThat(get("/api/subscription", beta).body().path("roomLimit").asInt()).isEqualTo(40);
        // Staff are limited too: the plan gives 3 and one manager exists.
        assertThat(post("/api/users", Map.of("username", "staff2", "fullName", "staff2", "role", "VIEWER",
                "password", STAFF_PASSWORD), alpha).status()).isEqualTo(201);
        assertThat(post("/api/users", Map.of("username", "staff3", "fullName", "staff3", "role", "VIEWER",
                "password", STAFF_PASSWORD), alpha).status()).isEqualTo(201);
        assertThat(post("/api/users", Map.of("username", "staff4", "fullName", "staff4", "role", "VIEWER",
                "password", STAFF_PASSWORD), alpha).code()).isEqualTo("PLAN_LIMIT_REACHED");
    }

    @Test
    void expiryGoesThroughGraceThenRestrictionAndPaymentRestores() throws Exception {
        String owner = ownerToken();
        long alphaId = companyId("alpha");
        jdbc.sql("UPDATE company_subscriptions SET trial_ends_on = ? WHERE organization_id = ?")
                .params(today.minusDays(3), alphaId).update();
        assertThat(get("/api/subscription", alpha).body().path("state").asString()).isEqualTo("GRACE");

        jdbc.sql("UPDATE company_subscriptions SET trial_ends_on = ? WHERE organization_id = ?")
                .params(today.minusDays(30), alphaId).update();
        assertThat(get("/api/subscription", alpha).body().path("state").asString()).isEqualTo("RESTRICTED");
        long type = jdbc.sql("SELECT id FROM room_types WHERE organization_id = ?").param(alphaId).query(Long.class).single();
        var refused = post("/api/rooms", Map.of("roomNumber", "102", "roomTypeId", type, "capacity", 2,
                "defaultPriceMinor", 25000, "currencyCode", "SAR"), alpha);
        assertThat(refused.code()).isEqualTo("SUBSCRIPTION_RESTRICTED");
        // Everything else still works, including guests and bookings.
        assertThat(post("/api/guests", Map.of("fullName", "Still works", "phone", "0509999999"), alpha).status()).isEqualTo(201);

        var paid = post("/api/platform/companies/" + alphaId + "/payments",
                Map.of("billing", "MONTHLY", "amountMinor", 59900, "currency", "SAR", "reference", "bank-1"), owner);
        assertThat(paid.status()).as(paid.raw()).isEqualTo(201);
        assertThat(paid.body().path("periodStart").asString()).isEqualTo(today.toString());
        assertThat(get("/api/subscription", alpha).body().path("state").asString()).isEqualTo("ACTIVE");
        assertThat(post("/api/rooms", Map.of("roomNumber", "102", "roomTypeId", type, "capacity", 2,
                "defaultPriceMinor", 25000, "currencyCode", "SAR"), alpha).status()).isEqualTo(201);

        // A mistake is reversed, not edited.
        var reversed = post("/api/platform/companies/" + alphaId + "/payments/" + paid.body().path("id").asLong()
                + "/reverse", Map.of("reason", "Entered twice"), owner);
        assertThat(reversed.status()).as(reversed.raw()).isEqualTo(200);
        assertThat(get("/api/subscription", alpha).body().path("state").asString()).isEqualTo("RESTRICTED");
        assertThat(jdbc.sql("SELECT COUNT(*) FROM subscription_payments WHERE organization_id = ?").param(alphaId)
                .query(Long.class).single()).isEqualTo(2);
    }

    @Test
    void aSuspendedCompanyCanReadButNotChange() throws Exception {
        String owner = ownerToken();
        long alphaId = companyId("alpha");
        assertThat(post("/api/platform/companies/" + alphaId + "/suspend", Map.of("reason", "Unpaid"), owner).status())
                .isEqualTo(200);
        assertThat(get("/api/guests", alpha).status()).isEqualTo(200);
        var refused = post("/api/guests", Map.of("fullName", "New", "phone", "0509999999"), alpha);
        assertThat(refused.status()).isEqualTo(403);
        assertThat(refused.code()).isEqualTo("SUBSCRIPTION_SUSPENDED");
        assertThat(post("/api/guests", Map.of("fullName", "New", "phone", "0509999999"), beta).status()).isEqualTo(201);
        assertThat(post("/api/platform/companies/" + alphaId + "/resume", Map.of(), owner).status()).isEqualTo(200);
        assertThat(post("/api/guests", Map.of("fullName", "New", "phone", "0509999999"), alpha).status()).isEqualTo(201);
    }

    // ---------- gateways ----------

    @Test
    void onlineGatewaysAreOfferedToTheOwnerCompanyOnly() throws Exception {
        var owner = get("/api/payment-gateways", ownerToken());
        var other = get("/api/payment-gateways", alpha);
        assertThat(owner.status()).isEqualTo(200);
        assertThat(owner.raw()).contains("\"configured\":true");
        assertThat(other.status()).isEqualTo(200);
        assertThat(other.raw()).doesNotContain("\"configured\":true");
    }

    // ---------- helpers ----------

    private Map<String, Object> registration(String code, String name, String username) {
        return new HashMap<>(Map.of("companyCode", code, "nameEn", name, "adminUsername", username,
                "adminPassword", STAFF_PASSWORD));
    }

    private void register(String code, String name, String username) throws Exception {
        var reply = post("/api/companies/register", registration(code, name, username), null);
        assertThat(reply.status()).as(reply.raw()).isEqualTo(201);
        throttle.clear();
    }

    private String companyToken(String code, String username) throws Exception {
        var reply = post("/api/auth/login", Map.of("companyCode", code, "username", username,
                "password", STAFF_PASSWORD), null);
        assertThat(reply.status()).as(reply.raw()).isEqualTo(200);
        return reply.body().path("token").asString();
    }

    private String ownerToken() throws Exception {
        var reply = post("/api/auth/login", Map.of("companyCode", "owner", "username", "admin",
                "password", ADMIN_PASSWORD), null);
        assertThat(reply.status()).as(reply.raw()).isEqualTo(200);
        return reply.body().path("token").asString();
    }

    private long companyId(String code) {
        return jdbc.sql("SELECT id FROM organizations WHERE slug = ?").param(code).query(Long.class).single();
    }

    private long planId(String code) {
        return jdbc.sql("SELECT id FROM subscription_plans WHERE code = ?").param(code).query(Long.class).single();
    }

    private Reply book(String token, long guest, long room) throws Exception {
        return post("/api/reservations", Map.of("guestId", guest, "roomId", room,
                "checkIn", today.plusDays(1).toString(), "checkOut", today.plusDays(2).toString(),
                "nightlyRateMinor", 10000, "currencyCode", "SAR"), token);
    }

    private Reply patch(String path, Object body, String token) throws Exception {
        return send(request(path, token).header("Content-Type", "application/json")
                .method("PATCH", HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))));
    }

    private long id(Reply reply) {
        assertThat(reply.status()).as(reply.raw()).isBetween(200, 201);
        return reply.body().path("id").asLong();
    }
}
