package com.royal.room;

import com.royal.media.MediaService;
import com.royal.tenant.TenantContext;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

@Repository
public class RoomRepository {
    public record Room(long id, String roomNumber, long roomTypeId, String roomTypeNameEn, String roomTypeNameAr,
                       int capacity, long defaultPriceMinor, RoomStatus status, String description,
                       boolean active, int version, String imageUrl, List<String> imageUrls,
                       String roomTypeDescriptionEn, String roomTypeDescriptionAr) {
        Room withImages(List<MediaService.Image> images) {
            var urls = images.stream().map(MediaService.Image::url).toList();
            return new Room(id, roomNumber, roomTypeId, roomTypeNameEn, roomTypeNameAr, capacity, defaultPriceMinor,
                    status, description, active, version, urls.isEmpty() ? null : urls.getFirst(), urls,
                    roomTypeDescriptionEn, roomTypeDescriptionAr);
        }
    }

    public record Details(String roomNumber, long roomTypeId, int capacity, long defaultPriceMinor,
                          String description) {}

    private static final String SELECT = "SELECT r.id, r.room_number, r.room_type_id, t.name_en, t.name_ar, "
            + "r.capacity, r.default_price_minor, r.status, r.description, r.active, r.version, t.description_en, t.description_ar "
            + "FROM rooms r JOIN room_types t ON t.id = r.room_type_id";

    private final JdbcClient jdbc;
    private final MediaService media;

    public RoomRepository(JdbcClient jdbc, MediaService media) {
        this.jdbc = jdbc;
        this.media = media;
    }

    public List<Room> find(Long roomTypeId, RoomStatus status, boolean includeInactive) {
        var conditions = new ArrayList<String>();
        var params = new ArrayList<Object>();
        conditions.add("r.organization_id = ?");
        params.add(TenantContext.id());
        if (!includeInactive) conditions.add("r.active");
        if (roomTypeId != null) {
            conditions.add("r.room_type_id = ?");
            params.add(roomTypeId);
        }
        if (status != null) {
            conditions.add("r.status = ?");
            params.add(status.name());
        }
        String where = conditions.isEmpty() ? "" : " WHERE " + String.join(" AND ", conditions);
        // Shorter numbers first, so 2 comes before 10.
        var found = jdbc.sql(SELECT + where + " ORDER BY CHAR_LENGTH(r.room_number), r.room_number")
                .params(params)
                .query((rs, i) -> map(rs))
                .list();
        var images = media.listAll(MediaService.Owner.ROOM_TYPE);
        return found.stream().map(r -> r.withImages(images.getOrDefault(r.roomTypeId(), List.of()))).toList();
    }

    public Optional<Room> findById(long id) {
        return jdbc.sql(SELECT + " WHERE r.id = ? AND r.organization_id = ?").params(id, TenantContext.id()).query((rs, i) -> map(rs)).optional()
                .map(r -> r.withImages(media.list(MediaService.Owner.ROOM_TYPE, r.roomTypeId())));
    }

    /** Holds the room's row until the transaction ends. */
    public Optional<Room> lockById(long id) {
        return jdbc.sql(SELECT + " WHERE r.id = ? AND r.organization_id = ? FOR UPDATE OF r").params(id, TenantContext.id()).query((rs, i) -> map(rs)).optional();
    }

    long create(Details d) {
        var keys = new GeneratedKeyHolder();
        jdbc.sql("INSERT INTO rooms (organization_id, room_number, room_type_id, capacity, default_price_minor, description) "
                        + "VALUES (?, ?, ?, ?, ?, ?)")
                .params(TenantContext.id(), d.roomNumber(), d.roomTypeId(), d.capacity(), d.defaultPriceMinor(), d.description())
                .update(keys);
        return keys.getKey().longValue();
    }

    void update(long id, Details d, boolean active) {
        jdbc.sql("UPDATE rooms SET room_number = ?, room_type_id = ?, capacity = ?, default_price_minor = ?, "
                        + "description = ?, active = ?, version = version + 1 WHERE id = ? AND organization_id = ?")
                .params(d.roomNumber(), d.roomTypeId(), d.capacity(), d.defaultPriceMinor(), d.description(), active, id,
                        TenantContext.id())
                .update();
    }

    void updateStatus(long id, RoomStatus status) {
        jdbc.sql("UPDATE rooms SET status = ?, version = version + 1 WHERE id = ? AND organization_id = ?")
                .params(status.name(), id, TenantContext.id())
                .update();
    }

    /** For check-out, inside its transaction and after {@link #lockById}. */
    public void markDirty(long id) {
        updateStatus(id, RoomStatus.DIRTY);
    }

    private static Room map(ResultSet rs) throws SQLException {
        return new Room(rs.getLong("id"), rs.getString("room_number"), rs.getLong("room_type_id"),
                rs.getString("name_en"), rs.getString("name_ar"), rs.getInt("capacity"),
                rs.getLong("default_price_minor"), RoomStatus.valueOf(rs.getString("status")),
                rs.getString("description"), rs.getBoolean("active"), rs.getInt("version"), null, List.of(),
                rs.getString("description_en"), rs.getString("description_ar"));
    }
}
