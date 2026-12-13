package com.royal.charge;

import com.royal.audit.AuditLog;
import com.royal.auth.CurrentUser;
import com.royal.auth.Permission;
import com.royal.auth.Requires;
import com.royal.common.Errors;
import com.royal.common.Text;
import com.royal.media.MediaService;
import com.royal.settings.SettingsRepository;
import com.royal.tenant.TenantContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.ArrayList;
import java.util.List;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/**
 * What the hotel sells besides rooms: the restaurant menu, laundry, spa and so on, with a price and a photo.
 * Staff pick from it when adding a charge; guests may browse the active items. Items are deactivated, not deleted.
 */
@RestController
public class CatalogController {
    private static final long MAX_PRICE_MINOR = 100_000_000_000L;

    public record Item(long id, ChargeCategory category, String nameEn, String nameAr, String descriptionEn,
                       String descriptionAr, long priceMinor, boolean active, int version, String imageUrl) {}

    public record Create(@NotNull ChargeCategory category, @NotBlank @Size(max = 120) String nameEn,
                         @Size(max = 120) String nameAr, @Size(max = 500) String descriptionEn,
                         @Size(max = 500) String descriptionAr, @NotNull @Min(1) @Max(MAX_PRICE_MINOR) Long priceMinor,
                         @NotBlank String currencyCode) {}

    public record Update(@NotNull ChargeCategory category, @NotBlank @Size(max = 120) String nameEn,
                         @Size(max = 120) String nameAr, @Size(max = 500) String descriptionEn,
                         @Size(max = 500) String descriptionAr, @NotNull @Min(1) @Max(MAX_PRICE_MINOR) Long priceMinor,
                         @NotBlank String currencyCode, @NotNull Boolean active, @NotNull Integer version) {}

    private static final String SELECT = "SELECT id, category, name_en, name_ar, description_en, description_ar, "
            + "price_minor, active, version FROM catalog_items WHERE organization_id = ?";

    private final JdbcClient jdbc;
    private final MediaService media;
    private final SettingsRepository settings;
    private final AuditLog audit;

    CatalogController(JdbcClient jdbc, MediaService media, SettingsRepository settings, AuditLog audit) {
        this.jdbc = jdbc;
        this.media = media;
        this.settings = settings;
        this.audit = audit;
    }

    /** Staff who add charges see the active items; managers may ask for the deactivated ones too. */
    @Requires(Permission.ADD_CHARGES)
    @GetMapping("/api/catalog")
    List<Item> list(@RequestAttribute(CurrentUser.ATTRIBUTE) CurrentUser user,
                    @RequestParam(required = false) ChargeCategory category,
                    @RequestParam(defaultValue = "false") boolean includeInactive) {
        boolean all = includeInactive && user.role().permissions().contains(Permission.MANAGE_CATALOG);
        return items(category, !all);
    }

    /** What a signed-in guest may browse: the active items of the hotel they signed up with. */
    @Requires(Permission.BOOK_ONLINE)
    @GetMapping("/api/portal/catalog")
    List<Item> forGuests(@RequestParam(required = false) ChargeCategory category) {
        return items(category, true);
    }

    @Requires(Permission.MANAGE_CATALOG)
    @PostMapping("/api/catalog")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public Item create(@RequestAttribute(CurrentUser.ATTRIBUTE) CurrentUser user, @Valid @RequestBody Create body) {
        requireCurrency(body.currencyCode());
        var keys = new GeneratedKeyHolder();
        try {
            jdbc.sql("INSERT INTO catalog_items (organization_id, category, name_en, name_ar, description_en, "
                            + "description_ar, price_minor) VALUES (?, ?, ?, ?, ?, ?, ?)")
                    .params(TenantContext.id(), body.category().name(), Text.trim(body.nameEn()),
                            Text.optional(body.nameAr()), Text.optional(body.descriptionEn()),
                            Text.optional(body.descriptionAr()), body.priceMinor())
                    .update(keys);
        } catch (DuplicateKeyException e) {
            throw duplicate();
        }
        long id = keys.getKey().longValue();
        audit.record(user.id(), "CATALOG_ITEM_CREATED", "CATALOG_ITEM", id, Text.trim(body.nameEn()));
        return find(id);
    }

    @Requires(Permission.MANAGE_CATALOG)
    @PutMapping("/api/catalog/{id}")
    @Transactional
    public Item update(@RequestAttribute(CurrentUser.ATTRIBUTE) CurrentUser user, @PathVariable long id,
                       @Valid @RequestBody Update body) {
        requireCurrency(body.currencyCode());
        find(id);
        int changed;
        try {
            changed = jdbc.sql("UPDATE catalog_items SET category = ?, name_en = ?, name_ar = ?, description_en = ?, "
                            + "description_ar = ?, price_minor = ?, active = ?, version = version + 1 "
                            + "WHERE id = ? AND organization_id = ? AND version = ?")
                    .params(body.category().name(), Text.trim(body.nameEn()), Text.optional(body.nameAr()),
                            Text.optional(body.descriptionEn()), Text.optional(body.descriptionAr()), body.priceMinor(),
                            body.active(), id, TenantContext.id(), body.version())
                    .update();
        } catch (DuplicateKeyException e) {
            throw duplicate();
        }
        if (changed == 0) throw Errors.stale();
        audit.record(user.id(), "CATALOG_ITEM_UPDATED", "CATALOG_ITEM", id,
                "%s, price %d, active=%s".formatted(Text.trim(body.nameEn()), body.priceMinor(), body.active()));
        return find(id);
    }

    private List<Item> items(ChargeCategory category, boolean activeOnly) {
        var sql = new StringBuilder(SELECT);
        var params = new ArrayList<Object>();
        params.add(TenantContext.id());
        if (activeOnly) sql.append(" AND active");
        if (category != null) {
            sql.append(" AND category = ?");
            params.add(category.name());
        }
        sql.append(" ORDER BY category, name_en");
        var images = media.listAll(MediaService.Owner.CATALOG_ITEM);
        return jdbc.sql(sql.toString()).params(params).query((rs, i) -> map(rs, images)).list();
    }

    private Item find(long id) {
        var images = media.listAll(MediaService.Owner.CATALOG_ITEM);
        return jdbc.sql(SELECT + " AND id = ?").params(TenantContext.id(), id).query((rs, i) -> map(rs, images))
                .optional().orElseThrow(Errors::notFound);
    }

    private void requireCurrency(String code) {
        if (!settings.lock().currencyCode().equals(code)) {
            throw Errors.conflict("CURRENCY_CHANGED", "The hotel's currency has changed. Reload and try again");
        }
    }

    private static RuntimeException duplicate() {
        return Errors.conflict("DUPLICATE_CATALOG_ITEM", "An item with this name already exists in this category");
    }

    private static Item map(java.sql.ResultSet rs, java.util.Map<Long, List<MediaService.Image>> images)
            throws java.sql.SQLException {
        long id = rs.getLong("id");
        var list = images.getOrDefault(id, List.of());
        return new Item(id, ChargeCategory.valueOf(rs.getString("category")), rs.getString("name_en"),
                rs.getString("name_ar"), rs.getString("description_en"), rs.getString("description_ar"),
                rs.getLong("price_minor"), rs.getBoolean("active"), rs.getInt("version"),
                list.isEmpty() ? null : list.getFirst().url());
    }
}
