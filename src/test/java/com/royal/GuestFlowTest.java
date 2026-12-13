package com.royal;

import static org.assertj.core.api.Assertions.assertThat;

import com.royal.auth.Role;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The guest's side: finding a hotel by its public page, booking, the bill in both languages, and cancelling. */
class GuestFlowTest extends IntegrationTest {
    private static final int RATE = 30000;
    private final LocalDate today = LocalDate.now(ZoneId.of("Asia/Riyadh"));
    private String admin;
    private long type;
    private long room;

    @BeforeEach
    void hotel() throws Exception {
        admin = admin();
        type = post("/api/room-types", Map.of("nameEn", "Sea View Room", "nameAr", "غرفة بإطلالة بحرية",
                "descriptionEn", "Wake up to the sea", "descriptionAr", "استيقظ على منظر البحر"), admin).body().path("id").asLong();
        room = post("/api/rooms", Map.of("roomNumber", "101", "roomTypeId", type, "capacity", 2, "defaultPriceMinor", RATE,
                "currencyCode", "SAR"), admin).body().path("id").asLong();
    }

    @Test
    void aHotelPageIsPublicAndShowsRoomTypesWithTextsAndPrices() throws Exception {
        var list = get("/api/public/hotels", null);
        assertThat(list.status()).isEqualTo(200);
        assertThat(list.body().get(0).path("companyCode").asString()).isEqualTo("owner");
        assertThat(list.body().get(0).path("fromPriceMinor").asLong()).isEqualTo(RATE);
        assertThat(get("/api/public/hotels?q=nothing-like-this", null).body().size()).isZero();

        var page = get("/api/public/hotels/owner", null).body();
        assertThat(page.path("roomTypes").get(0).path("descriptionAr").asString()).isEqualTo("استيقظ على منظر البحر");
        assertThat(page.path("roomTypes").get(0).path("nameAr").asString()).isEqualTo("غرفة بإطلالة بحرية");
        var offers = get("/api/public/hotels/owner/offers?checkIn=" + today.plusDays(3) + "&checkOut=" + today.plusDays(5), null);
        assertThat(offers.status()).as(offers.raw()).isEqualTo(200);
        assertThat(offers.body().get(0).path("totalMinor").asLong()).isEqualTo(2L * RATE);
        assertThat(get("/api/public/hotels/missing-hotel", null).status()).isEqualTo(404);
    }

    @Test
    void aSuspendedOrSwitchedOffHotelIsNotPublic() throws Exception {
        post("/api/companies/register", Map.of("companyCode", "beta", "nameEn", "Beta Hotel", "adminUsername", "manager",
                "adminPassword", STAFF_PASSWORD), null);
        throttle.clear();
        assertThat(get("/api/public/hotels/beta", null).status()).isEqualTo(200);
        long beta = jdbc.sql("SELECT id FROM organizations WHERE slug = 'beta'").query(Long.class).single();
        assertThat(post("/api/platform/companies/" + beta + "/suspend", Map.of("reason", "unpaid"), admin).status()).isEqualTo(200);
        assertThat(get("/api/public/hotels/beta", null).status()).isEqualTo(404);
        assertThat(get("/api/public/hotels", null).raw()).doesNotContain("beta");
        assertThat(patch("/api/platform/companies/" + beta, Map.of("active", false), admin).status()).isEqualTo(200);
        assertThat(get("/api/public/hotels/beta", null).status()).isEqualTo(404);
    }

    @Test
    void theGuestSeesTheBillInBothLanguagesAndCancelsWithACode() throws Exception {
        long item = post("/api/catalog", Map.of("category", "RESTAURANT", "nameEn", "Mixed Grill Platter", "nameAr", "مشاوي مشكلة",
                "priceMinor", 9500, "currencyCode", "SAR"), admin).body().path("id").asLong();
        String guest = signUp("sara");
        long stay = post("/api/portal/reservations", bookBody(0, 2), guest).body().path("id").asLong();
        assertThat(get("/api/portal/reservations", guest).body().get(0).path("roomTypeNameAr").asString()).isEqualTo("غرفة بإطلالة بحرية");

        // The hotel approves, checks the guest in and adds a catalog item to the bill.
        var res = get("/api/reservations/" + stay, admin).body();
        assertThat(post("/api/reservations/" + stay + "/approve", Map.of("version", res.path("version").asInt()), admin).status()).isEqualTo(200);
        var add = post("/api/reservations/" + stay + "/charges", new HashMap<>(Map.of("category", "RESTAURANT", "catalogItemId", item,
                "quantity", 2, "unitPriceMinor", 9500, "currencyCode", "SAR", "requestKey", UUID.randomUUID().toString())), admin);
        assertThat(add.code()).isEqualTo("NOT_IN_HOUSE");
        jdbc.sql("UPDATE reservations SET status = 'CHECKED_IN', checked_in_at = NOW(6), checked_in_by = 1 WHERE id = ?").param(stay).update();
        add = post("/api/reservations/" + stay + "/charges", new HashMap<>(Map.of("category", "RESTAURANT", "catalogItemId", item,
                "quantity", 2, "unitPriceMinor", 9500, "currencyCode", "SAR", "requestKey", UUID.randomUUID().toString())), admin);
        assertThat(add.status()).as(add.raw()).isEqualTo(201);
        assertThat(add.body().path("description").asString()).isEqualTo("Mixed Grill Platter");
        assertThat(add.body().path("descriptionAr").asString()).isEqualTo("مشاوي مشكلة");

        var invoice = get("/api/portal/reservations/" + stay, guest).body();
        var lines = invoice.path("lines");
        assertThat(lines.get(0).path("kind").asString()).isEqualTo("ROOM");
        assertThat(lines.get(0).path("descriptionAr").asString()).isEqualTo("غرفة 101، ليلتان");
        assertThat(lines.get(0).path("descriptionEn").asString()).isEqualTo("Room 101, 2 nights");
        assertThat(lines.get(1).path("descriptionAr").asString()).isEqualTo("مشاوي مشكلة");
        assertThat(lines.get(1).path("amountMinor").asLong()).isEqualTo(19000);

        // Another guest cannot read it.
        assertThat(get("/api/portal/reservations/" + stay, signUp("daniel")).status()).isEqualTo(404);

        // Cancelling online records a code the screens translate.
        jdbc.sql("UPDATE reservations SET status = 'RESERVED', checked_in_at = NULL, checked_in_by = NULL WHERE id = ?").param(stay).update();
        long second = post("/api/portal/reservations", bookBody(10, 12), guest).body().path("id").asLong();
        var cancelled = post("/api/portal/reservations/" + second + "/cancel", Map.of("version", 0), guest);
        assertThat(cancelled.status()).as(cancelled.raw()).isEqualTo(200);
        assertThat(cancelled.body().path("cancelReasonCode").asString()).isEqualTo("GUEST_ONLINE");

        // A desk cancellation carries the staff member's code.
        long desk = post("/api/guests", Map.of("fullName", "Lina Haddad", "phone", "0501234567"), admin).body().path("id").asLong();
        long booked = post("/api/reservations", Map.of("guestId", desk, "roomId", room, "checkIn", today.plusDays(20).toString(),
                "checkOut", today.plusDays(22).toString(), "nightlyRateMinor", RATE, "currencyCode", "SAR"), admin).body().path("id").asLong();
        var byDesk = post("/api/reservations/" + booked + "/cancel", Map.of("reason", "Change of travel plans",
                "reasonCode", "PLANS_CHANGED", "version", 0), admin);
        assertThat(byDesk.body().path("cancelReasonCode").asString()).isEqualTo("PLANS_CHANGED");
        assertThat(post("/api/reservations/" + booked + "/cancel", Map.of("reasonCode", "bad code", "version", 1), admin).status()).isEqualTo(400);
    }

    @Test
    void staffNamesComeInBothLanguagesEverywhere() throws Exception {
        var created = post("/api/users", Map.of("username", "majed", "fullNameEn", "Majed Al-Ghamdi", "fullNameAr", "ماجد الغامدي",
                "role", "RECEPTIONIST", "password", STAFF_PASSWORD), admin);
        assertThat(created.status()).as(created.raw()).isEqualTo(201);
        assertThat(created.body().path("fullNameEn").asString()).isEqualTo("Majed Al-Ghamdi");
        assertThat(created.body().path("fullNameAr").asString()).isEqualTo("ماجد الغامدي");
        assertThat(created.body().path("fullName").asString()).isEqualTo("Majed Al-Ghamdi");

        // A single name still works for older clients and fills the language it is written in.
        var legacy = post("/api/users", Map.of("username", "old", "fullName", "سعد", "role", "EMPLOYEE", "password", STAFF_PASSWORD), admin);
        assertThat(legacy.body().path("fullNameAr").asString()).isEqualTo("سعد");
        assertThat(legacy.body().path("fullNameEn").asString()).isEqualTo("سعد");  // nothing better to show
        assertThat(post("/api/users", Map.of("username", "nobody", "role", "EMPLOYEE", "password", STAFF_PASSWORD), admin).code())
                .isEqualTo("NAME_REQUIRED");

        String majed = token("majed", STAFF_PASSWORD);
        var me = get("/api/auth/me", majed).body();
        assertThat(me.path("fullNameEn").asString()).isEqualTo("Majed Al-Ghamdi");
        assertThat(me.path("fullNameAr").asString()).isEqualTo("ماجد الغامدي");
        assertThat(get("/api/users", admin).raw()).contains("ماجد الغامدي").contains("Majed Al-Ghamdi");

        long guest = post("/api/guests", Map.of("fullName", "Lina Haddad", "phone", "0501234567"), majed).body().path("id").asLong();
        long stay = post("/api/reservations", Map.of("guestId", guest, "roomId", room, "checkIn", today.toString(),
                "checkOut", today.plusDays(2).toString(), "nightlyRateMinor", RATE, "currencyCode", "SAR"), majed).body().path("id").asLong();
        var reservation = get("/api/reservations/" + stay, admin).body();
        assertThat(reservation.path("createdBy").asString()).isEqualTo("Majed Al-Ghamdi");
        assertThat(reservation.path("names").path("createdByEn").asString()).isEqualTo("Majed Al-Ghamdi");
        assertThat(reservation.path("names").path("createdByAr").asString()).isEqualTo("ماجد الغامدي");

        assertThat(post("/api/reservations/" + stay + "/check-in", Map.of("version", 0), majed).status()).isEqualTo(200);
        var stayed = get("/api/reservations/" + stay, admin).body().path("stayed");
        assertThat(stayed.path("checkedInByAr").asString()).isEqualTo("ماجد الغامدي");
        assertThat(stayed.path("checkedInByEn").asString()).isEqualTo("Majed Al-Ghamdi");

        var charge = post("/api/reservations/" + stay + "/charges", new HashMap<>(Map.of("category", "ROOM_SERVICE", "description", "Tea",
                "quantity", 1, "unitPriceMinor", 1000, "currencyCode", "SAR", "requestKey", UUID.randomUUID().toString())), majed);
        assertThat(charge.body().path("recordedByAr").asString()).isEqualTo("ماجد الغامدي");
        assertThat(charge.body().path("recordedByEn").asString()).isEqualTo("Majed Al-Ghamdi");

        var payment = post("/api/reservations/" + stay + "/payments", new HashMap<>(Map.of("amountMinor", 1000, "method", "CASH", "currencyCode", "SAR",
                "requestKey", UUID.randomUUID().toString())), majed);
        assertThat(payment.status()).as(payment.raw()).isEqualTo(201);
        assertThat(payment.body().path("recordedByAr").asString()).isEqualTo("ماجد الغامدي");
        assertThat(get("/api/payments", admin).raw()).contains("\"recordedByEn\":\"Majed Al-Ghamdi\"");
    }

    @Test
    void arabicTextSurvivesTheDatabase() throws Exception {
        String arabic = "منتجع لؤلؤة الخليج – الدوحة";
        long guest = post("/api/guests", Map.of("fullName", "خالد الدوسري", "phone", "0501234567", "notes", arabic), admin).body().path("id").asLong();
        var read = get("/api/guests/" + guest, admin).body();
        assertThat(read.path("fullName").asString()).isEqualTo("خالد الدوسري");
        assertThat(read.path("notes").asString()).isEqualTo(arabic);
    }

    // ---------- helpers ----------

    private Reply patch(String path, Object body, String token) throws Exception {
        return send(request(path, token).header("Content-Type", "application/json")
                .method("PATCH", java.net.http.HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))));
    }

    private Map<String, Object> bookBody(int from, int to) {
        return new HashMap<>(Map.of("roomTypeId", type, "capacity", 2, "nightlyRateMinor", RATE,
                "checkIn", today.plusDays(from).toString(), "checkOut", today.plusDays(to).toString(), "currencyCode", "SAR"));
    }

    private String signUp(String username) throws Exception {
        var reply = post("/api/auth/sign-up", Map.of("companyCode", "owner", "fullName", username + " Guest",
                "phone", "0501234567", "username", username, "password", STAFF_PASSWORD), null);
        assertThat(reply.status()).as(reply.raw()).isEqualTo(201);
        return reply.body().path("token").asString();
    }
}
