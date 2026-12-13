package com.royal.user;

import com.royal.auth.Role;
import com.royal.common.StaffNames;
import com.royal.tenant.TenantContext;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

@Repository
public class UserRepository {
    public record Credentials(long id, String username, String fullName, String fullNameEn, String fullNameAr,
                              String passwordHash, Role role, boolean active) {}
    /** {@code fullName} is the older single name; the two others always hold a name to show. */
    public record Summary(long id, String username, String fullName, String fullNameEn, String fullNameAr, Role role,
                          boolean active) {}

    private final JdbcClient jdbc;

    public UserRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Credentials> findByUsername(String username) {
        return jdbc.sql("SELECT u.id, u.username, u.full_name, " + StaffNames.columns("u", "full_name") + ", u.password_hash, u.role, u.active "
                + "FROM users u WHERE u.organization_id = ? AND u.username = ?")
                .params(TenantContext.id(), username)
                .query((rs, i) -> new Credentials(rs.getLong("id"), rs.getString("username"),
                        rs.getString("full_name"), rs.getString("full_name_en"), rs.getString("full_name_ar"),
                        rs.getString("password_hash"),
                        Role.valueOf(rs.getString("role")), rs.getBoolean("active")))
                .optional();
    }

    public List<Summary> findAll() {
        return jdbc.sql("SELECT u.id, u.username, u.full_name, " + StaffNames.columns("u", "full_name") + ", u.role, u.active FROM users u "
                + "WHERE u.organization_id = ? AND u.role <> 'GUEST' ORDER BY u.username")
                .param(TenantContext.id())
                .query((rs, i) -> new Summary(rs.getLong("id"), rs.getString("username"), rs.getString("full_name"),
                        rs.getString("full_name_en"), rs.getString("full_name_ar"), Role.valueOf(rs.getString("role")), rs.getBoolean("active")))
                .list();
    }

    /** Every user of every company: only for deciding whether first-time setup is still needed. */
    public long countAll() {
        return jdbc.sql("SELECT COUNT(*) FROM users").query(Long.class).single();
    }

    /** Active staff accounts of the current company (guest accounts are not staff). */
    public long countActiveStaff() {
        return jdbc.sql("SELECT COUNT(*) FROM users WHERE organization_id = ? AND active AND role <> 'GUEST'")
                .param(TenantContext.id()).query(Long.class).single();
    }

    public long create(String username, String fullName, String passwordHash, Role role) {
        return create(username, fullName, null, null, passwordHash, role);
    }

    public long create(String username, String fullName, String fullNameEn, String fullNameAr, String passwordHash,
                       Role role) {
        var keys = new GeneratedKeyHolder();
        jdbc.sql("INSERT INTO users (organization_id, username, full_name, full_name_en, full_name_ar, password_hash, role) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?)")
                .params(TenantContext.id(), username, fullName, fullNameEn, fullNameAr, passwordHash, role.name())
                .update(keys);
        return keys.getKey().longValue();
    }

    public void updatePassword(long id, String passwordHash) {
        jdbc.sql("UPDATE users SET password_hash = ? WHERE id = ? AND organization_id = ?")
                .params(passwordHash, id, TenantContext.id()).update();
    }

    public Optional<Summary> findById(long id) {
        return jdbc.sql("SELECT u.id, u.username, u.full_name, " + StaffNames.columns("u", "full_name") + ", u.role, u.active FROM users u "
                + "WHERE u.id = ? AND u.organization_id = ?")
                .params(id, TenantContext.id())
                .query((rs, i) -> new Summary(rs.getLong("id"), rs.getString("username"), rs.getString("full_name"),
                        rs.getString("full_name_en"), rs.getString("full_name_ar"), Role.valueOf(rs.getString("role")), rs.getBoolean("active")))
                .optional();
    }

    /** Holds every active admin's row until the transaction ends, and returns their ids. */
    List<Long> lockActiveAdminIds() {
        return jdbc.sql("SELECT id FROM users WHERE organization_id = ? AND role IN ('ADMIN', 'SUPER_ADMIN') AND active "
                        + "ORDER BY id FOR UPDATE")
                .param(TenantContext.id())
                .query(Long.class)
                .list();
    }

    void update(long id, String fullName, String fullNameEn, String fullNameAr, Role role, boolean active) {
        jdbc.sql("UPDATE users SET full_name = ?, full_name_en = ?, full_name_ar = ?, role = ?, active = ? "
                        + "WHERE id = ? AND organization_id = ?")
                .params(fullName, fullNameEn, fullNameAr, role.name(), active, id, TenantContext.id())
                .update();
    }
}
