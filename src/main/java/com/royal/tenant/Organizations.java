package com.royal.tenant;

import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Companies. The owner company is the first one (lowest id): the platform operator, never charged. */
@Repository
public class Organizations {
    public record Company(long id, String slug, String nameEn, String nameAr, boolean active,
                          java.time.Instant createdAt) {}

    private final JdbcClient jdbc;

    public Organizations(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public long ownerId() {
        return jdbc.sql("SELECT COALESCE(MIN(id), 0) FROM organizations").query(Long.class).single();
    }

    public boolean isOwner(long id) { return id == ownerId(); }

    public Optional<Company> findBySlug(String slug) {
        return jdbc.sql("SELECT id, slug, name_en, name_ar, active, created_at FROM organizations WHERE slug = ?")
                .param(slug == null ? "" : slug.trim().toLowerCase())
                .query(Organizations::map).optional();
    }

    public Optional<Company> findById(long id) {
        return jdbc.sql("SELECT id, slug, name_en, name_ar, active, created_at FROM organizations WHERE id = ?")
                .param(id).query(Organizations::map).optional();
    }

    public List<Company> findAll() {
        return jdbc.sql("SELECT id, slug, name_en, name_ar, active, created_at FROM organizations ORDER BY id")
                .query(Organizations::map).list();
    }

    /** The only company on the server, when there is just one: sign-in needs no company code then. */
    public Optional<Company> onlyCompany() {
        var all = jdbc.sql("SELECT id, slug, name_en, name_ar, active, created_at FROM organizations ORDER BY id LIMIT 2")
                .query(Organizations::map).list();
        return all.size() == 1 ? Optional.of(all.get(0)) : Optional.empty();
    }

    public long create(String slug, String nameEn, String nameAr) {
        var keys = new org.springframework.jdbc.support.GeneratedKeyHolder();
        jdbc.sql("INSERT INTO organizations (slug, name_en, name_ar) VALUES (?, ?, ?)")
                .params(slug, nameEn, nameAr).update(keys);
        return keys.getKey().longValue();
    }

    public void setActive(long id, boolean active) {
        jdbc.sql("UPDATE organizations SET active = ? WHERE id = ?").params(active, id).update();
    }

    private static Company map(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
        return new Company(rs.getLong("id"), rs.getString("slug"), rs.getString("name_en"),
                rs.getString("name_ar"), rs.getBoolean("active"), rs.getTimestamp("created_at").toInstant());
    }
}
