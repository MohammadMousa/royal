package com.royal.settings;

import com.royal.tenant.TenantContext;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Currency;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class SettingsRepository {
    private static final String SELECT =
            "SELECT hotel_name_en, hotel_name_ar, currency_code, time_zone, version, organization_id, "
            + "(SELECT m.file_name FROM media_files m WHERE m.organization_id = hotel_settings.organization_id "
            + "AND m.owner_type = 'HOTEL' ORDER BY m.id LIMIT 1) AS cover, accent_color, theme_key, nav_layout, "
            + "(SELECT m.file_name FROM media_files m WHERE m.organization_id = hotel_settings.organization_id "
            + "AND m.owner_type = 'HOTEL_LOGO' ORDER BY m.id LIMIT 1) AS logo FROM hotel_settings WHERE organization_id = ";

    private final JdbcClient jdbc;

    private final Clock clock;

    public SettingsRepository(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public HotelSettings get() {
        return jdbc.sql(SELECT + "?").param(TenantContext.id()).query((rs, i) -> map(rs)).single();
    }

    /**
     * Like {@link #lock}, but bookings may hold it together. It only keeps the settings from being changed.
     */
    public HotelSettings lockShared() {
        return jdbc.sql(SELECT + "? FOR SHARE").param(TenantContext.id()).query((rs, i) -> map(rs)).single();
    }

    /**
     * Reads the settings and holds their row until the transaction ends. Anything that saves a price
     * takes this lock, so the currency cannot change underneath it.
     */
    public HotelSettings lock() {
        return jdbc.sql(SELECT + "? FOR UPDATE").param(TenantContext.id()).query((rs, i) -> map(rs)).single();
    }

    void update(String nameEn, String nameAr, String currencyCode, String timeZone) {
        jdbc.sql("UPDATE hotel_settings SET hotel_name_en = ?, hotel_name_ar = ?, currency_code = ?, "
                        + "time_zone = ?, version = version + 1 WHERE organization_id = ?")
                .params(nameEn, nameAr, currencyCode, timeZone, TenantContext.id())
                .update();
        // The company list shows the same name.
        jdbc.sql("UPDATE organizations SET name_en = ?, name_ar = ? WHERE id = ?")
                .params(nameEn, nameAr, TenantContext.id()).update();
    }

    private HotelSettings map(ResultSet rs) throws SQLException {
        String code = rs.getString("currency_code");
        return new HotelSettings(rs.getString("hotel_name_en"), rs.getString("hotel_name_ar"), code,
                Currency.getInstance(code).getDefaultFractionDigits(), rs.getString("time_zone"),
                rs.getInt("version"), LocalDate.now(clock.withZone(ZoneId.of(rs.getString("time_zone")))),
                rs.getString("cover") == null ? null
                        : com.royal.media.MediaService.url(rs.getLong("organization_id"), rs.getString("cover")),
                rs.getString("logo") == null ? null
                        : com.royal.media.MediaService.url(rs.getLong("organization_id"), rs.getString("logo")),
                rs.getString("accent_color"), rs.getString("theme_key"), rs.getString("nav_layout"));
    }

    public record Branding(String logoUrl, String accentColor, String themeKey, String navLayout) {}

    /** Logo and colour of any company, without a tenant context (login, public pages). */
    public Branding branding(long organizationId) {
        return jdbc.sql(SELECT + "?").param(organizationId).query((rs, i) -> {
            var h = map(rs);
            return new Branding(h.logoUrl(), h.accentColor(), h.themeKey(), h.navLayout());
        }).optional().orElse(new Branding(null, null, null, null));
    }

    void setBranding(String color, String theme, String layout) {
        jdbc.sql("UPDATE hotel_settings SET accent_color = ?, theme_key = ?, nav_layout = ? WHERE organization_id = ?")
                .params(color, theme, layout, TenantContext.id()).update();
    }
}
