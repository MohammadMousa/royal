package com.royal.media;

import com.royal.audit.AuditLog;
import com.royal.auth.CurrentUser;
import com.royal.auth.Permission;
import com.royal.auth.PublicEndpoint;
import com.royal.auth.Requires;
import com.royal.common.Errors;
import com.royal.media.MediaService.Image;
import com.royal.media.MediaService.Owner;
import com.royal.tenant.TenantContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

/**
 * Photo upload and public serving.
 * Reading a photo needs no sign-in (an image tag cannot send a token); its address contains a random name
 * that only the owning company's screens ever hand out.
 */
@RestController
public class MediaController {
    public static final int ROOM_TYPE_MAX = 4;
    private static final Pattern NAME = Pattern.compile("[0-9a-f]{32}\\.(jpg|png|webp)");

    public record Order(@NotNull List<Long> imageIds) {}

    private final MediaService media;
    private final JdbcClient jdbc;
    private final AuditLog audit;

    MediaController(MediaService media, JdbcClient jdbc, AuditLog audit) {
        this.media = media;
        this.jdbc = jdbc;
        this.audit = audit;
    }

    @PublicEndpoint
    @GetMapping("/api/media/{organizationId}/{name}")
    ResponseEntity<Resource> serve(@PathVariable long organizationId, @PathVariable String name) {
        if (!NAME.matcher(name).matches()) throw Errors.notFound();
        var stored = media.find(organizationId, name).orElseThrow(Errors::notFound);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(stored.contentType()))
                .cacheControl(CacheControl.maxAge(Duration.ofDays(365)).cachePublic().immutable())
                .header("X-Content-Type-Options", "nosniff")
                .body(new FileSystemResource(stored.file()));
    }

    // ---------- room types: up to 4 photos, the first is the cover ----------

    @Requires(Permission.MANAGE_ROOMS)
    @PostMapping(path = "/api/room-types/{id}/images", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    Image addRoomTypeImage(@RequestAttribute(CurrentUser.ATTRIBUTE) CurrentUser user, @PathVariable long id,
                           @RequestPart("file") MultipartFile file) {
        requireOwned("room_types", id);
        var image = media.add(Owner.ROOM_TYPE, id, file, ROOM_TYPE_MAX);
        audit.record(user.id(), "ROOM_TYPE_IMAGE_ADDED", "ROOM_TYPE", id);
        return image;
    }

    @Requires(Permission.MANAGE_ROOMS)
    @PutMapping("/api/room-types/{id}/images/order")
    List<Image> orderRoomTypeImages(@PathVariable long id, @Valid @RequestBody Order body) {
        requireOwned("room_types", id);
        return media.reorder(Owner.ROOM_TYPE, id, body.imageIds());
    }

    @Requires(Permission.MANAGE_ROOMS)
    @DeleteMapping("/api/room-types/{id}/images/{imageId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteRoomTypeImage(@RequestAttribute(CurrentUser.ATTRIBUTE) CurrentUser user, @PathVariable long id,
                             @PathVariable long imageId) {
        requireOwned("room_types", id);
        media.delete(Owner.ROOM_TYPE, id, imageId);
        audit.record(user.id(), "ROOM_TYPE_IMAGE_REMOVED", "ROOM_TYPE", id);
    }

    // ---------- catalog items: one photo, replaced by uploading again ----------

    @Requires(Permission.MANAGE_CATALOG)
    @PutMapping(path = "/api/catalog/{id}/image", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    Image setCatalogImage(@RequestAttribute(CurrentUser.ATTRIBUTE) CurrentUser user, @PathVariable long id,
                          @RequestPart("file") MultipartFile file) {
        requireOwned("catalog_items", id);
        var image = media.add(Owner.CATALOG_ITEM, id, file, 1);
        audit.record(user.id(), "CATALOG_IMAGE_SET", "CATALOG_ITEM", id);
        return image;
    }

    @Requires(Permission.MANAGE_CATALOG)
    @DeleteMapping("/api/catalog/{id}/image")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteCatalogImage(@PathVariable long id) {
        requireOwned("catalog_items", id);
        media.removeAll(Owner.CATALOG_ITEM, id);
    }

    // ---------- the hotel's own cover photo ----------

    @Requires(Permission.MANAGE_SETTINGS)
    @PutMapping(path = "/api/settings/cover-image", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    Image setCover(@RequestPart("file") MultipartFile file) {
        return media.add(Owner.HOTEL, TenantContext.id(), file, 1);
    }

    @Requires(Permission.MANAGE_SETTINGS)
    @DeleteMapping("/api/settings/cover-image")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteCover() {
        media.removeAll(Owner.HOTEL, TenantContext.id());
    }

    // ---------- the hotel's square logo ----------

    @Requires(Permission.MANAGE_SETTINGS)
    @PutMapping(path = "/api/settings/logo", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    Image setLogo(@RequestPart("file") MultipartFile file) {
        return media.add(Owner.HOTEL_LOGO, TenantContext.id(), file, 1);
    }

    @Requires(Permission.MANAGE_SETTINGS)
    @DeleteMapping("/api/settings/logo")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteLogo() {
        media.removeAll(Owner.HOTEL_LOGO, TenantContext.id());
    }

    private void requireOwned(String table, long id) {
        boolean found = jdbc.sql("SELECT COUNT(*) FROM " + table + " WHERE id = ? AND organization_id = ?")
                .params(id, TenantContext.id()).query(Long.class).single() > 0;
        if (!found) throw Errors.notFound();
    }
}
