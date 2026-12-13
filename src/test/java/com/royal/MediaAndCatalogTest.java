package com.royal;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.net.http.HttpRequest;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Photos for room types, catalog items and the hotel; the catalog itself; and who can reach what. */
class MediaAndCatalogTest extends IntegrationTest {
    // A tiny but valid-looking JPEG and PNG header followed by filler: the server sniffs the first bytes.
    private static final byte[] JPEG = bytes(0xFF, 0xD8, 0xFF, 0xE0, 0, 0x10, 'J', 'F', 'I', 'F', 0, 1, 1, 0, 0, 1);
    private static final byte[] PNG = bytes(0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0x0D, 'I', 'H', 'D', 'R');

    private String admin;
    private String other;
    private long type;

    @BeforeEach
    void setUp() throws Exception {
        admin = admin();
        post("/api/companies/register", Map.of("companyCode", "beta", "nameEn", "Beta Hotel",
                "adminUsername", "manager", "adminPassword", STAFF_PASSWORD), null);
        throttle.clear();
        other = token2("beta", "manager");
        type = post("/api/room-types", Map.of("nameEn", "Double"), admin).body().path("id").asLong();
    }

    @Test
    void roomTypeKeepsUpToFourPhotosAndTheFirstIsTheCover() throws Exception {
        long first = 0;
        for (int i = 0; i < 4; i++) {
            var reply = upload("POST", "/api/room-types/" + type + "/images", i % 2 == 0 ? JPEG : PNG, admin);
            assertThat(reply.status()).as(reply.raw()).isEqualTo(201);
            if (i == 0) first = reply.body().path("id").asLong();
            assertThat(reply.body().path("url").asString()).startsWith("/api/media/1/");
        }
        assertThat(upload("POST", "/api/room-types/" + type + "/images", JPEG, admin).code()).isEqualTo("IMAGE_LIMIT");

        var list = get("/api/room-types", admin).body().get(0);
        assertThat(list.path("images").size()).isEqualTo(4);
        assertThat(list.path("imageUrl").asString()).isEqualTo(list.path("images").get(0).path("url").asString());

        // Moving the last photo to the front makes it the cover.
        long last = list.path("images").get(3).path("id").asLong();
        var order = new java.util.ArrayList<Long>();
        order.add(last);
        list.path("images").forEach(n -> { if (n.path("id").asLong() != last) order.add(n.path("id").asLong()); });
        assertThat(put("/api/room-types/" + type + "/images/order", Map.of("imageIds", order), admin).status()).isEqualTo(200);
        assertThat(get("/api/room-types", admin).body().get(0).path("images").get(0).path("id").asLong()).isEqualTo(last);

        assertThat(delete("/api/room-types/" + type + "/images/" + first, admin).status()).isEqualTo(204);
        assertThat(get("/api/room-types", admin).body().get(0).path("images").size()).isEqualTo(3);

        // Rooms carry their type's photos.
        post("/api/rooms", Map.of("roomNumber", "101", "roomTypeId", type, "capacity", 2, "defaultPriceMinor", 25000,
                "currencyCode", "SAR"), admin);
        assertThat(get("/api/rooms", admin).body().get(0).path("imageUrl").asString()).startsWith("/api/media/1/");
    }

    @Test
    void photosAreServedPublicallyAndOnlyAsRealImages() throws Exception {
        var url = upload("POST", "/api/room-types/" + type + "/images", PNG, admin).body().path("url").asString();
        var response = http.send(request(url, null).GET().build(), java.net.http.HttpResponse.BodyHandlers.ofByteArray());
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Content-Type")).hasValue("image/png");
        assertThat(response.headers().firstValue("Cache-Control").orElse("")).contains("immutable");
        assertThat(response.body()).isEqualTo(PNG);

        // Not an image, even with an image's name and type.
        var fake = upload("POST", "/api/room-types/" + type + "/images", "<script>alert(1)</script>".getBytes(), admin);
        assertThat(fake.status()).isEqualTo(400);
        assertThat(fake.code()).isEqualTo("UNSUPPORTED_IMAGE");
        // Too big.
        assertThat(upload("POST", "/api/room-types/" + type + "/images", withHeader(JPEG, 5 * 1024 * 1024 + 10), admin)
                .code()).isEqualTo("FILE_TOO_LARGE");
        // Unknown names, and names guessed with the wrong company, are not found.
        assertThat(get("/api/media/1/" + "0".repeat(32) + ".jpg", null).status()).isEqualTo(404);
        assertThat(get(url.replace("/media/1/", "/media/2/"), null).status()).isEqualTo(404);
        assertThat(http.send(request("/api/media/1/..%2F..%2Fetc%2Fpasswd", null).GET().build(),
                java.net.http.HttpResponse.BodyHandlers.discarding()).statusCode()).isIn(400, 404);
    }

    @Test
    void anotherCompanyCannotTouchMyRoomTypePhotos() throws Exception {
        long image = upload("POST", "/api/room-types/" + type + "/images", JPEG, admin).body().path("id").asLong();
        assertThat(upload("POST", "/api/room-types/" + type + "/images", JPEG, other).status()).isEqualTo(404);
        assertThat(delete("/api/room-types/" + type + "/images/" + image, other).status()).isEqualTo(404);
        assertThat(put("/api/room-types/" + type + "/images/order", Map.of("imageIds", java.util.List.of(image)), other)
                .status()).isEqualTo(404);
        // Their own list shows nothing of mine.
        assertThat(get("/api/room-types", other).raw()).doesNotContain("/api/media/1/");
        assertThat(get("/api/room-types", admin).body().get(0).path("images").size()).isEqualTo(1);
        // Staff without room management cannot upload.
        assertThat(upload("POST", "/api/room-types/" + type + "/images", JPEG, staff("desk", com.royal.auth.Role.RECEPTIONIST))
                .status()).isEqualTo(403);
    }

    @Test
    void catalogItemsHaveAPriceAPhotoAndStayInTheirCompany() throws Exception {
        var created = post("/api/catalog", Map.of("category", "RESTAURANT", "nameEn", "Grilled Hammour",
                "nameAr", "هامور مشوي", "descriptionEn", "Fresh catch with lemon butter", "priceMinor", 8500,
                "currencyCode", "SAR"), admin);
        assertThat(created.status()).as(created.raw()).isEqualTo(201);
        long item = created.body().path("id").asLong();
        assertThat(post("/api/catalog", Map.of("category", "RESTAURANT", "nameEn", "Grilled Hammour", "priceMinor", 1,
                "currencyCode", "SAR"), admin).code()).isEqualTo("DUPLICATE_CATALOG_ITEM");

        var photo = upload("PUT", "/api/catalog/" + item + "/image", JPEG, admin);
        assertThat(photo.status()).as(photo.raw()).isEqualTo(200);
        var again = upload("PUT", "/api/catalog/" + item + "/image", PNG, admin); // replaces
        assertThat(again.status()).isEqualTo(200);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM media_files WHERE owner_type = 'CATALOG_ITEM'").query(Long.class).single()).isEqualTo(1);
        var list = get("/api/catalog?category=RESTAURANT", admin).body();
        assertThat(list.get(0).path("imageUrl").asString()).isEqualTo(again.body().path("url").asString());

        var reception = staff("desk", com.royal.auth.Role.RECEPTIONIST);
        assertThat(get("/api/catalog", reception).status()).isEqualTo(200);
        assertThat(post("/api/catalog", Map.of("category", "SPA", "nameEn", "Massage", "priceMinor", 1, "currencyCode", "SAR"),
                reception).status()).isEqualTo(403);

        // Deactivated items leave the staff list but a manager can still ask for them.
        var item0 = list.get(0);
        assertThat(put("/api/catalog/" + item, Map.of("category", "RESTAURANT", "nameEn", "Grilled Hammour",
                "priceMinor", 9000, "currencyCode", "SAR", "active", false, "version", item0.path("version").asInt()), admin)
                .status()).isEqualTo(200);
        assertThat(get("/api/catalog", reception).body().size()).isZero();
        assertThat(get("/api/catalog?includeInactive=true", admin).body().size()).isEqualTo(1);

        // The other hotel sees nothing and cannot change it.
        assertThat(get("/api/catalog?includeInactive=true", other).body().size()).isZero();
        assertThat(upload("PUT", "/api/catalog/" + item + "/image", JPEG, other).status()).isEqualTo(404);
        assertThat(delete("/api/catalog/" + item + "/image", other).status()).isEqualTo(404);
    }

    @Test
    void hotelCoverPhotoShowsInSettings() throws Exception {
        assertThat(get("/api/settings", admin).body().path("coverImageUrl").isNull()).isTrue();
        var up = upload("PUT", "/api/settings/cover-image", JPEG, admin);
        assertThat(up.status()).isEqualTo(200);
        assertThat(get("/api/settings", admin).body().path("coverImageUrl").asString()).isEqualTo(up.body().path("url").asString());
        assertThat(get("/api/settings", other).body().path("coverImageUrl").isNull()).isTrue();
    }

    @Test
    void brandingReachesSettingsLoginMeAndPublicPage() throws Exception {
        assertThat(put("/api/settings/branding", Map.of("accentColor", "nothex"), admin).status()).isEqualTo(400);
        assertThat(put("/api/settings/branding", Map.of("accentColor", "#14b8a6"), admin).body().path("accentColor").asString())
                .isEqualTo("#14B8A6");
        assertThat(put("/api/settings/branding", Map.of("themeKey", "neon"), admin).status()).isEqualTo(400);
        assertThat(put("/api/settings/branding", Map.of("navLayout", "left"), admin).status()).isEqualTo(400);
        var themed = put("/api/settings/branding", Map.of("accentColor", "#14b8a6", "themeKey", "ocean-dark", "navLayout", "top"), admin);
        assertThat(themed.body().path("themeKey").asString()).isEqualTo("ocean-dark");
        assertThat(get("/api/auth/me", admin).body().path("navLayout").asString()).isEqualTo("top");
        assertThat(get("/api/auth/me", other).body().path("themeKey").isNull()).isTrue();
        var logo = upload("PUT", "/api/settings/logo", PNG, admin);
        assertThat(logo.status()).isEqualTo(200);
        String url = logo.body().path("url").asString();

        assertThat(get("/api/settings", admin).body().path("logoUrl").asString()).isEqualTo(url);
        var me = get("/api/auth/me", admin).body();
        assertThat(me.path("logoUrl").asString()).isEqualTo(url);
        assertThat(me.path("accentColor").asString()).isEqualTo("#14B8A6");
        // Another hotel is untouched.
        assertThat(get("/api/auth/me", other).body().path("logoUrl").isNull()).isTrue();
        assertThat(get("/api/settings", other).body().path("accentColor").isNull()).isTrue();

        // Clearing works.
        assertThat(delete("/api/settings/logo", admin).status()).isEqualTo(204);
        assertThat(put("/api/settings/branding", java.util.Collections.singletonMap("accentColor", null), admin).status()).isEqualTo(200);
        assertThat(get("/api/auth/me", admin).body().path("logoUrl").isNull()).isTrue();
    }

    // ---------- helpers ----------

    private String token2(String code, String username) throws Exception {
        return post("/api/auth/login", Map.of("companyCode", code, "username", username, "password", STAFF_PASSWORD), null)
                .body().path("token").asString();
    }

    private Reply delete(String path, String token) throws Exception {
        return send(request(path, token).DELETE());
    }

    private Reply upload(String method, String path, byte[] file, String token) throws Exception {
        String boundary = "----royaltest";
        var out = new ByteArrayOutputStream();
        out.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"photo.jpg\"\r\n"
                + "Content-Type: image/jpeg\r\n\r\n").getBytes());
        out.write(file);
        out.write(("\r\n--" + boundary + "--\r\n").getBytes());
        return send(request(path, token).header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .method(method, HttpRequest.BodyPublishers.ofByteArray(out.toByteArray())));
    }

    private static byte[] bytes(int... values) {
        byte[] b = new byte[values.length];
        for (int i = 0; i < b.length; i++) b[i] = (byte) values[i];
        return b;
    }

    private static byte[] withHeader(byte[] header, int size) {
        byte[] b = new byte[size];
        System.arraycopy(header, 0, b, 0, header.length);
        return b;
    }
}
