package com.royal.room;

import com.royal.audit.AuditLog;
import com.royal.media.MediaService;
import com.royal.tenant.TenantContext;
import com.royal.auth.CurrentUser;
import com.royal.auth.Permission;
import com.royal.auth.Requires;
import com.royal.common.Errors;
import com.royal.common.Text;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/room-types")
public class RoomTypeController {
    public record RoomType(long id, String nameEn, String nameAr, String descriptionEn, String descriptionAr,
                           boolean active, int version, String imageUrl, List<MediaService.Image> images) {
        RoomType withImages(List<MediaService.Image> list) {
            return new RoomType(id, nameEn, nameAr, descriptionEn, descriptionAr, active, version, list.isEmpty() ? null : list.getFirst().url(), list);
        }
    }
    public record Create(@NotBlank @Size(max = 80) String nameEn, @Size(max = 80) String nameAr,
                         @Size(max = 500) String descriptionEn, @Size(max = 500) String descriptionAr) {}
    public record Update(@NotBlank @Size(max = 80) String nameEn, @Size(max = 80) String nameAr,
                         @Size(max = 500) String descriptionEn, @Size(max = 500) String descriptionAr,
                         @NotNull Boolean active, @NotNull Integer version) {}

    private static final String SELECT = "SELECT id, name_en, name_ar, description_en, description_ar, active, version FROM room_types";

    private final JdbcClient jdbc;
    private final AuditLog audit;
    private final MediaService media;

    public RoomTypeController(JdbcClient jdbc, AuditLog audit, MediaService media) {
        this.media = media;
        this.jdbc = jdbc;
        this.audit = audit;
    }

    @Requires(Permission.VIEW_OPERATIONS)
    @GetMapping
    List<RoomType> list() {
        var images = media.listAll(MediaService.Owner.ROOM_TYPE);
        return jdbc.sql(SELECT + " WHERE organization_id = ? ORDER BY name_en").param(TenantContext.id())
                .query((rs, i) -> map(rs)).list().stream()
                .map(t -> t.withImages(images.getOrDefault(t.id(), List.of()))).toList();
    }

    @Requires(Permission.MANAGE_ROOMS)
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public RoomType create(@RequestAttribute(CurrentUser.ATTRIBUTE) CurrentUser user, @Valid @RequestBody Create body) {
        var keys = new GeneratedKeyHolder();
        try {
            jdbc.sql("INSERT INTO room_types (organization_id, name_en, name_ar, description_en, description_ar) "
                            + "VALUES (?, ?, ?, ?, ?)")
                    .params(TenantContext.id(), Text.trim(body.nameEn()), Text.optional(body.nameAr()),
                            Text.optional(body.descriptionEn()), Text.optional(body.descriptionAr()))
                    .update(keys);
        } catch (DuplicateKeyException e) {
            throw duplicate();
        }
        long id = keys.getKey().longValue();
        audit.record(user.id(), "ROOM_TYPE_CREATED", "ROOM_TYPE", id, Text.trim(body.nameEn()));
        return find(id);
    }

    @Requires(Permission.MANAGE_ROOMS)
    @PutMapping("/{id}")
    @Transactional
    public RoomType update(@RequestAttribute(CurrentUser.ATTRIBUTE) CurrentUser user, @PathVariable long id,
                           @Valid @RequestBody Update body) {
        find(id);
        try {
            int changed = jdbc.sql("UPDATE room_types SET name_en = ?, name_ar = ?, description_en = ?, description_ar = ?, active = ?, "
                            + "version = version + 1 WHERE id = ? AND organization_id = ? AND version = ?")
                    .params(Text.trim(body.nameEn()), Text.optional(body.nameAr()), Text.optional(body.descriptionEn()),
                            Text.optional(body.descriptionAr()), body.active(), id,
                            TenantContext.id(), body.version())
                    .update();
            if (changed == 0) throw Errors.stale();
        } catch (DuplicateKeyException e) {
            throw duplicate();
        }
        audit.record(user.id(), "ROOM_TYPE_UPDATED", "ROOM_TYPE", id,
                "%s, active=%s".formatted(Text.trim(body.nameEn()), body.active()));
        return find(id);
    }

    private RoomType find(long id) {
        return jdbc.sql(SELECT + " WHERE id = ? AND organization_id = ?").params(id, TenantContext.id()).query((rs, i) -> map(rs)).optional()
                .map(t -> t.withImages(media.list(MediaService.Owner.ROOM_TYPE, id)))
                .orElseThrow(Errors::notFound);
    }

    private static RuntimeException duplicate() {
        return Errors.conflict("DUPLICATE_ROOM_TYPE", "A room type with this name already exists");
    }

    private static RoomType map(ResultSet rs) throws SQLException {
        return new RoomType(rs.getLong("id"), rs.getString("name_en"), rs.getString("name_ar"),
                rs.getString("description_en"), rs.getString("description_ar"), rs.getBoolean("active"), rs.getInt("version"), null, List.of());
    }
}
