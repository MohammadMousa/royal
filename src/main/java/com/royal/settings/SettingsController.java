package com.royal.settings;

import com.royal.audit.AuditLog;
import com.royal.tenant.TenantContext;
import com.royal.auth.CurrentUser;
import com.royal.auth.Permission;
import com.royal.auth.Requires;
import com.royal.auth.SignedIn;
import com.royal.common.Errors;
import com.royal.common.Text;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.ZoneId;
import java.util.Currency;
import java.util.Locale;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/settings")
public class SettingsController {
    public record Update(@NotBlank @Size(max = 150) String hotelNameEn, @Size(max = 150) String hotelNameAr,
                         @NotBlank String currencyCode, @NotBlank @Size(max = 60) String timeZone,
                         @NotNull Integer version) {}

    /** All three values are replaced together; null clears one (classic theme, sidebar, no accent). */
    public record Branding(@Pattern(regexp = "#[0-9A-Fa-f]{6}") String accentColor, String themeKey, String navLayout) {}

    /** Theme names: a base plus an optional -light or -dark. Keep in step with the dashboard's themes. */
    static final java.util.Set<String> THEMES = java.util.Set.of("classic", "midnight", "ocean", "forest", "sand", "rose");
    static final java.util.Set<String> LAYOUTS = java.util.Set.of("sidebar", "top", "rail");

    static boolean validTheme(String key) {
        return THEMES.contains(key.replaceFirst("-(light|dark)$", ""));
    }

    private final SettingsRepository settings;
    private final JdbcClient jdbc;
    private final AuditLog audit;

    public SettingsController(SettingsRepository settings, JdbcClient jdbc, AuditLog audit) {
        this.settings = settings;
        this.jdbc = jdbc;
        this.audit = audit;
    }

    /** Hotel name, currency and today's date: every signed-in user needs them, guests included. */
    @SignedIn
    @GetMapping
    HotelSettings get() {
        return settings.get();
    }

    /** Sets (or with null clears) the accent colour. The logo is uploaded at /api/settings/logo. */
    @Requires(Permission.MANAGE_SETTINGS)
    @PutMapping("/branding")
    public HotelSettings branding(@RequestAttribute(CurrentUser.ATTRIBUTE) CurrentUser user,
                                  @Valid @RequestBody Branding body) {
        String color = body.accentColor() == null ? null : body.accentColor().toUpperCase(Locale.ROOT);
        if (body.themeKey() != null && !validTheme(body.themeKey())) {
            throw Errors.badRequest("INVALID_THEME", "Unknown theme");
        }
        if (body.navLayout() != null && !LAYOUTS.contains(body.navLayout())) {
            throw Errors.badRequest("INVALID_NAV_LAYOUT", "Layout must be sidebar, top or rail");
        }
        settings.setBranding(color, body.themeKey(), body.navLayout());
        audit.record(user.id(), "BRANDING_UPDATED", "SETTINGS", TenantContext.id(),
                "accent %s, theme %s, layout %s".formatted(color, body.themeKey(), body.navLayout()));
        return settings.get();
    }

    @Requires(Permission.MANAGE_SETTINGS)
    @PutMapping
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public HotelSettings update(@RequestAttribute(CurrentUser.ATTRIBUTE) CurrentUser user,
                                @Valid @RequestBody Update body) {
        HotelSettings current = settings.lock();
        if (current.version() != body.version()) throw Errors.stale();

        String code = body.currencyCode().strip().toUpperCase(Locale.ROOT);
        int decimals = decimalsOf(code);
        String zone = body.timeZone().strip();
        if (!ZoneId.getAvailableZoneIds().contains(zone)) {
            throw Errors.badRequest("INVALID_TIME_ZONE", "Unknown time zone");
        }
        // Agreed rates must keep their meaning.
        if (!code.equals(current.currencyCode())
                && jdbc.sql("SELECT COUNT(*) FROM reservations WHERE organization_id = ?")
                        .param(TenantContext.id()).query(Long.class).single() > 0) {
            throw Errors.conflict("CURRENCY_LOCKED", "The currency cannot change once there are reservations");
        }
        // Prices are stored in the smallest unit: 25000 is 250.00 SAR but 25.000 KWD.
        if (decimals != current.currencyDecimals()
                && jdbc.sql("SELECT COUNT(*) FROM rooms WHERE organization_id = ?")
                        .param(TenantContext.id()).query(Long.class).single() > 0) {
            throw Errors.conflict("CURRENCY_DECIMALS_LOCKED",
                    "Rooms already have prices, so the new currency must use the same number of decimals");
        }
        settings.update(Text.trim(body.hotelNameEn()), Text.optional(body.hotelNameAr()), code, zone);
        audit.record(user.id(), "SETTINGS_UPDATED", "SETTINGS", TenantContext.id(),
                "currency %s -> %s, time zone %s -> %s".formatted(current.currencyCode(), code, current.timeZone(), zone));
        return settings.get();
    }

    private static int decimalsOf(String code) {
        try {
            int decimals = Currency.getInstance(code).getDefaultFractionDigits();
            if (decimals >= 0) return decimals;
        } catch (IllegalArgumentException ignored) {
            // Reported below.
        }
        throw Errors.badRequest("INVALID_CURRENCY", "Unknown currency");
    }
}
