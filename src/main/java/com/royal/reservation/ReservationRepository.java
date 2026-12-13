package com.royal.reservation;

import com.royal.common.StaffNames;
import com.royal.common.Text;
import com.royal.tenant.TenantContext;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

@Repository
class ReservationRepository {
    record Stay(long guestId, long roomId, LocalDate checkIn, LocalDate checkOut, long nightlyRateMinor, String notes) {
        long nights() { return ChronoUnit.DAYS.between(checkIn, checkOut); }
        long totalMinor() { return Math.multiplyExact(nights(), nightlyRateMinor); }
    }

    record Filter(ReservationStatus status, Long guestId, Long roomId, String query, LocalDate from, LocalDate to,
                  boolean awaitingApproval) {
        Filter(ReservationStatus status, Long guestId, Long roomId, String query, LocalDate from, LocalDate to) {
            this(status, guestId, roomId, query, from, to, false);
        }
    }

    private static final String FROM = " FROM reservations r "
            + "JOIN guests g ON g.id = r.guest_id JOIN rooms m ON m.id = r.room_id JOIN room_types rt ON rt.id = m.room_type_id "
            + "JOIN users cu ON cu.id = r.created_by LEFT JOIN users xu ON xu.id = r.cancelled_by "
            + "LEFT JOIN users iu ON iu.id = r.checked_in_by LEFT JOIN users ou ON ou.id = r.checked_out_by "
            + "LEFT JOIN users au ON au.id = r.approved_by JOIN hotel_settings hs ON hs.organization_id = r.organization_id";

    private static final String SELECT = "SELECT r.*, g.full_name AS guest_name, g.phone AS guest_phone, "
            + "m.room_number, m.room_type_id, rt.name_en AS type_name_en, rt.name_ar AS type_name_ar, cu.full_name AS created_by_name, " + StaffNames.columns("cu", "created_by") + ", " + StaffNames.columns("xu", "cancelled_by")
            + ", " + StaffNames.columns("iu", "checked_in_by") + ", " + StaffNames.columns("ou", "checked_out_by") + ", " + StaffNames.columns("au", "approved_by")
            + ", "
            + " xu.full_name AS cancelled_by_name, "
            + "iu.full_name AS checked_in_by_name, ou.full_name AS checked_out_by_name, "
            + "au.full_name AS approved_by_name, hs.time_zone, " + ReservationLedger.EXTRAS + " AS extras_minor, "
            + ReservationLedger.CHARGE + " AS charge_minor, " + ReservationLedger.PAID + " AS paid_minor" + FROM;

    private static final DateTimeFormatter LOCAL = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm", Locale.ROOT);

    private final JdbcClient jdbc;
    private final com.royal.media.MediaService media;

    ReservationRepository(JdbcClient jdbc, com.royal.media.MediaService media) {
        this.jdbc = jdbc;
        this.media = media;
    }

    private List<Reservation> withImages(List<Reservation> list) {
        if (list.isEmpty()) return list;
        var images = media.listAll(com.royal.media.MediaService.Owner.ROOM_TYPE);
        return list.stream().map(r -> r.withImages(images.getOrDefault(r.roomTypeId(), List.of()))).toList();
    }

    Optional<Reservation> findById(long id) {
        return jdbc.sql(SELECT + " WHERE r.id = ? AND r.organization_id = ?").params(id, TenantContext.id()).query((rs, i) -> map(rs)).optional()
                .map(r -> r.withImages(media.list(com.royal.media.MediaService.Owner.ROOM_TYPE, r.roomTypeId())));
    }

    /** Holds the reservation's own row until the transaction ends. */
    boolean lock(long id) {
        return jdbc.sql("SELECT id FROM reservations WHERE id = ? AND organization_id = ? FOR UPDATE")
                .params(id, TenantContext.id())
                .query(Long.class).optional().isPresent();
    }

    /** Newest arrivals first. */
    List<Reservation> search(Filter filter, int limit, long offset) {
        var params = new HashMap<String, Object>();
        String where = where(filter, params);
        params.put("limit", limit);
        params.put("offset", offset);
        return withImages(jdbc.sql(SELECT + where + " ORDER BY r.check_in DESC, r.id DESC LIMIT :limit OFFSET :offset")
                .params(params)
                .query((rs, i) -> map(rs))
                .list());
    }

    long count(Filter filter) {
        var params = new HashMap<String, Object>();
        String where = where(filter, params);
        return jdbc.sql("SELECT COUNT(*)" + FROM + where).params(params).query(Long.class).single();
    }

    private static String where(Filter f, Map<String, Object> params) {
        var conditions = new ArrayList<String>();
        conditions.add("r.organization_id = :org");
        params.put("org", TenantContext.id());
        if (f.status() != null) {
            conditions.add("r.status = :status");
            params.put("status", f.status().name());
        }
        if (f.awaitingApproval()) conditions.add("r.status = 'RESERVED' AND r.approval = 'PENDING'");
        if (f.guestId() != null) {
            conditions.add("r.guest_id = :guestId");
            params.put("guestId", f.guestId());
        }
        if (f.roomId() != null) {
            conditions.add("r.room_id = :roomId");
            params.put("roomId", f.roomId());
        }
        // Stays with at least one night in [from, to).
        if (f.from() != null) {
            conditions.add("r.check_out > :from");
            params.put("from", f.from());
        }
        if (f.to() != null) {
            conditions.add("r.check_in < :to");
            params.put("to", f.to());
        }
        if (f.query() != null && !f.query().isBlank()) {
            String term = f.query().strip();
            String match = "r.reservation_number LIKE :term OR g.full_name LIKE :term";
            params.put("term", Text.likeContains(term));
            String digits = Text.digits(term);
            if (!digits.isEmpty() && term.codePoints().allMatch(c -> Character.isDigit(c) || " +-()".indexOf(c) >= 0)) {
                match += " OR g.phone_digits LIKE :digits";
                params.put("digits", Text.likeContains(digits));
            }
            conditions.add("(" + match + ")");
        }
        return conditions.isEmpty() ? "" : " WHERE " + String.join(" AND ", conditions);
    }

    /** Active reservations of the room that are not over yet, soonest first. */
    List<Reservation> openForRoom(long roomId, LocalDate today) {
        return withImages(jdbc.sql(SELECT + " WHERE r.organization_id = :org AND r.room_id = :roomId AND r.status IN ('RESERVED', 'CHECKED_IN') "
                        + "AND (r.status = 'CHECKED_IN' OR r.check_out > :today) ORDER BY r.check_in, r.id")
                .param("org", TenantContext.id())
                .param("roomId", roomId)
                .param("today", today)
                .query((rs, i) -> map(rs))
                .list());
    }

    /**
     * Must run after the room is locked, in a READ_COMMITTED transaction; otherwise two requests
     * could both see the room as free.
     */
    boolean isTaken(long roomId, LocalDate from, LocalDate to, LocalDate today, Long excludeId) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM reservations r WHERE r.organization_id = :org AND r.room_id = :roomId AND "
                        + Occupancy.OVERLAPS + " AND r.id <> :excludeId)")
                .param("org", TenantContext.id())
                .param("roomId", roomId)
                .param("from", from)
                .param("to", to)
                .param("today", today)
                .param("excludeId", excludeId == null ? -1L : excludeId)
                .query(Boolean.class)
                .single();
    }

    long insert(Stay s, long createdBy) {
        var keys = new GeneratedKeyHolder();
        jdbc.sql("INSERT INTO reservations (organization_id, guest_id, room_id, check_in, check_out, "
                        + "nightly_rate_minor, total_minor, notes, created_by) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)")
                .params(TenantContext.id(), s.guestId(), s.roomId(), s.checkIn(), s.checkOut(), s.nightlyRateMinor(), s.totalMinor(),
                        s.notes(), createdBy)
                .update(keys);
        long id = keys.getKey().longValue();
        jdbc.sql("UPDATE reservations SET reservation_number = CONCAT('R-', LPAD(id, GREATEST(6, LENGTH(id)), '0')) "
                        + "WHERE id = ? AND organization_id = ?")
                .params(id, TenantContext.id())
                .update();
        return id;
    }

    void update(long id, Stay s) {
        jdbc.sql("UPDATE reservations SET guest_id = ?, room_id = ?, check_in = ?, check_out = ?, "
                        + "nightly_rate_minor = ?, total_minor = ?, notes = ?, version = version + 1 WHERE id = ? AND organization_id = ?")
                .params(s.guestId(), s.roomId(), s.checkIn(), s.checkOut(), s.nightlyRateMinor(), s.totalMinor(),
                        s.notes(), id, TenantContext.id())
                .update();
    }

    /** Marks a booking just inserted as made online by the guest, waiting for the hotel's approval. */
    void markOnline(long id) {
        jdbc.sql("UPDATE reservations SET source = 'ONLINE', approval = 'PENDING' WHERE id = ? AND organization_id = ?")
                .params(id, TenantContext.id()).update();
    }

    void approve(long id, long userId, Instant at) {
        jdbc.sql("UPDATE reservations SET approval = 'APPROVED', approved_by = ?, approved_at = ?, "
                        + "version = version + 1 WHERE id = ? AND organization_id = ?")
                .params(userId, Timestamp.from(at), id, TenantContext.id())
                .update();
    }

    void cancel(long id, String reason, String reasonCode, long userId, Instant at) {
        jdbc.sql("UPDATE reservations SET status = 'CANCELLED', cancel_reason = ?, cancel_reason_code = ?, cancelled_by = ?, "
                        + "cancelled_at = ?, version = version + 1 WHERE id = ? AND organization_id = ?")
                .params(reason, reasonCode, userId, Timestamp.from(at), id, TenantContext.id())
                .update();
    }

    /** True if a guest, of any reservation, is physically in the room. Same rule about locking as isTaken. */
    boolean isOccupied(long roomId) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM reservations WHERE room_id = ? AND organization_id = ? AND status = 'CHECKED_IN')")
                .params(roomId, TenantContext.id())
                .query(Boolean.class)
                .single();
    }

    boolean hasOpenPaymentLink(long id) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM payment_links WHERE reservation_id = ? AND organization_id = ? "
                        + "AND status IN ('CREATING', 'PENDING'))")
                .params(id, TenantContext.id())
                .query(Boolean.class)
                .single();
    }

    void checkIn(long id, long userId, Instant at) {
        jdbc.sql("UPDATE reservations SET status = 'CHECKED_IN', checked_in_at = ?, checked_in_by = ?, "
                        + "version = version + 1 WHERE id = ? AND organization_id = ?")
                .params(Timestamp.from(at), userId, id, TenantContext.id())
                .update();
    }

    void extend(long id, LocalDate checkOut, long totalMinor) {
        jdbc.sql("UPDATE reservations SET check_out = ?, total_minor = ?, version = version + 1 WHERE id = ? AND organization_id = ?")
                .params(checkOut, totalMinor, id, TenantContext.id())
                .update();
    }

    void checkOut(long id, long userId, Instant at, long chargedNights, long finalTotalMinor) {
        jdbc.sql("UPDATE reservations SET status = 'CHECKED_OUT', checked_out_at = ?, checked_out_by = ?, "
                        + "charged_nights = ?, final_total_minor = ?, version = version + 1 WHERE id = ? AND organization_id = ?")
                .params(Timestamp.from(at), userId, chargedNights, finalTotalMinor, id, TenantContext.id())
                .update();
    }

    private static Reservation.Stayed stayed(ResultSet rs) throws SQLException {
        ZoneId zone = ZoneId.of(rs.getString("time_zone"));
        Instant in = instant(rs, "checked_in_at");
        Instant out = instant(rs, "checked_out_at");
        int nights = rs.getInt("charged_nights");
        Integer chargedNights = rs.wasNull() ? null : nights;
        long total = rs.getLong("final_total_minor");
        Long finalTotal = rs.wasNull() ? null : total;
        return new Reservation.Stayed(in, local(in, zone), rs.getString("checked_in_by_name"), out,
                local(out, zone), rs.getString("checked_out_by_name"), chargedNights, finalTotal,
                rs.getString("checked_in_by_en"), rs.getString("checked_in_by_ar"), rs.getString("checked_out_by_en"),
                rs.getString("checked_out_by_ar"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }

    private static String local(Instant instant, ZoneId zone) {
        return instant == null ? null : LOCAL.format(instant.atZone(zone));
    }

    private static Reservation map(ResultSet rs) throws SQLException {
        LocalDate checkIn = rs.getObject("check_in", LocalDate.class);
        LocalDate checkOut = rs.getObject("check_out", LocalDate.class);
        Timestamp cancelledAt = rs.getTimestamp("cancelled_at");
        return new Reservation(rs.getLong("id"), rs.getString("reservation_number"), rs.getLong("guest_id"),
                rs.getString("guest_name"), rs.getString("guest_phone"), rs.getLong("room_id"),
                rs.getString("room_number"), checkIn, checkOut, ChronoUnit.DAYS.between(checkIn, checkOut),
                rs.getLong("nightly_rate_minor"), rs.getLong("total_minor"),
                ReservationStatus.valueOf(rs.getString("status")), rs.getString("notes"),
                rs.getString("cancel_reason"), cancelledAt == null ? null : cancelledAt.toInstant(),
                rs.getString("cancelled_by_name"), rs.getString("created_by_name"),
                rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("updated_at").toInstant(),
                rs.getInt("version"), stayed(rs), new Reservation.Money(rs.getLong("charge_minor"),
                        rs.getLong("paid_minor"), rs.getLong("charge_minor") - rs.getLong("paid_minor"),
                        rs.getLong("extras_minor")),
                rs.getString("source"), rs.getString("approval"), rs.getString("approved_by_name"),
                rs.getLong("room_type_id"), rs.getString("type_name_en"), rs.getString("type_name_ar"), null, List.of(),
                rs.getString("cancel_reason_code"),
                new Reservation.Names(rs.getString("created_by_en"), rs.getString("created_by_ar"),
                        rs.getString("cancelled_by_en"), rs.getString("cancelled_by_ar"),
                        rs.getString("approved_by_en"), rs.getString("approved_by_ar")));
    }
}
