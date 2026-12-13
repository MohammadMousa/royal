package com.royal.room;

import com.royal.audit.AuditLog;
import com.royal.subscription.SubscriptionService;
import com.royal.tenant.TenantContext;
import com.royal.auth.CurrentUser;
import com.royal.auth.Permission;
import com.royal.auth.Requires;
import com.royal.common.ApiException;
import com.royal.common.Errors;
import com.royal.common.Text;
import com.royal.settings.SettingsRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.List;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/** Rooms are deactivated, never deleted. */
@RestController
@RequestMapping("/api/rooms")
public class RoomController {
    private static final long MAX_PRICE_MINOR = 1_000_000_000_000L;

    /** {@code currencyCode} says which currency the caller entered the price in. */
    public record Create(@NotBlank @Size(max = 20) String roomNumber, @NotNull Long roomTypeId,
                         @NotNull @Min(1) @Max(50) Integer capacity,
                         @NotNull @Min(0) @Max(MAX_PRICE_MINOR) Long defaultPriceMinor,
                         @NotBlank String currencyCode, @Size(max = 500) String description) {}

    public record Update(@NotBlank @Size(max = 20) String roomNumber, @NotNull Long roomTypeId,
                         @NotNull @Min(1) @Max(50) Integer capacity,
                         @NotNull @Min(0) @Max(MAX_PRICE_MINOR) Long defaultPriceMinor,
                         @NotBlank String currencyCode, @Size(max = 500) String description,
                         @NotNull Boolean active, @NotNull Integer version) {}

    public record StatusChange(@NotNull RoomStatus status, @NotNull Integer version) {}

    private final RoomRepository rooms;
    private final SettingsRepository settings;
    private final JdbcClient jdbc;
    private final AuditLog audit;
    private final SubscriptionService subscriptions;

    public RoomController(RoomRepository rooms, SettingsRepository settings, JdbcClient jdbc, AuditLog audit,
                          SubscriptionService subscriptions) {
        this.subscriptions = subscriptions;
        this.rooms = rooms;
        this.settings = settings;
        this.jdbc = jdbc;
        this.audit = audit;
    }

    @Requires(Permission.VIEW_OPERATIONS)
    @GetMapping
    List<RoomRepository.Room> list(@RequestParam(required = false) Long roomTypeId,
                                   @RequestParam(required = false) RoomStatus status,
                                   @RequestParam(defaultValue = "false") boolean includeInactive) {
        return rooms.find(roomTypeId, status, includeInactive);
    }

    @Requires(Permission.MANAGE_ROOMS)
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public RoomRepository.Room create(@RequestAttribute(CurrentUser.ATTRIBUTE) CurrentUser user,
                                      @Valid @RequestBody Create body) {
        requireCurrency(body.currencyCode());
        requireUsableType(body.roomTypeId());
        subscriptions.requireRoomForRoom();
        long id;
        try {
            id = rooms.create(new RoomRepository.Details(Text.trim(body.roomNumber()), body.roomTypeId(),
                    body.capacity(), body.defaultPriceMinor(), Text.optional(body.description())));
        } catch (DuplicateKeyException e) {
            throw duplicate();
        }
        audit.record(user.id(), "ROOM_CREATED", "ROOM", id,
                "number=%s, price=%d %s".formatted(Text.trim(body.roomNumber()), body.defaultPriceMinor(), body.currencyCode()));
        return rooms.findById(id).orElseThrow(Errors::notFound);
    }

    @Requires(Permission.MANAGE_ROOMS)
    @PutMapping("/{id}")
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public RoomRepository.Room update(@RequestAttribute(CurrentUser.ATTRIBUTE) CurrentUser user,
                                      @PathVariable long id, @Valid @RequestBody Update body) {
        requireCurrency(body.currencyCode());
        var current = rooms.lockById(id).orElseThrow(Errors::notFound);
        if (current.version() != body.version()) throw Errors.stale();
        if (!current.active() && body.active()) subscriptions.requireRoomForRoom();
        if (current.active() && !body.active() && isOccupied(id)) {
            throw Errors.conflict("ROOM_OCCUPIED", "A guest is checked into this room");
        }
        // A room may keep a type that has since been deactivated.
        if (current.roomTypeId() != body.roomTypeId()) requireUsableType(body.roomTypeId());
        try {
            rooms.update(id, new RoomRepository.Details(Text.trim(body.roomNumber()), body.roomTypeId(),
                    body.capacity(), body.defaultPriceMinor(), Text.optional(body.description())), body.active());
        } catch (DuplicateKeyException e) {
            throw duplicate();
        }
        audit.record(user.id(), "ROOM_UPDATED", "ROOM", id,
                "number %s -> %s, price %d -> %d, active %s -> %s".formatted(current.roomNumber(),
                        Text.trim(body.roomNumber()), current.defaultPriceMinor(), body.defaultPriceMinor(),
                        current.active(), body.active()));
        return rooms.findById(id).orElseThrow(Errors::notFound);
    }

    /**
     * Anyone who may mark rooms clean can turn a DIRTY room CLEAN. Every other change, including
     * starting or ending maintenance, needs permission to manage rooms.
     */
    @Requires(Permission.MARK_ROOM_CLEAN)
    @PostMapping("/{id}/status")
    @Transactional
    public RoomRepository.Room changeStatus(@RequestAttribute(CurrentUser.ATTRIBUTE) CurrentUser user,
                                            @PathVariable long id, @Valid @RequestBody StatusChange body) {
        var current = rooms.lockById(id).orElseThrow(Errors::notFound);
        boolean cleaning = current.status() == RoomStatus.DIRTY && body.status() == RoomStatus.CLEAN;
        if (!cleaning && !user.role().permissions().contains(Permission.MANAGE_ROOMS)) throw ApiException.forbidden();
        if (current.version() != body.version()) throw Errors.stale();
        if (!current.active()) throw Errors.conflict("ROOM_INACTIVE", "This room is deactivated");
        if (current.status() != body.status()) {
            rooms.updateStatus(id, body.status());
            audit.record(user.id(), "ROOM_STATUS_CHANGED", "ROOM", id, current.status() + " -> " + body.status());
        }
        return rooms.findById(id).orElseThrow(Errors::notFound);
    }

    private boolean isOccupied(long roomId) {
        return jdbc.sql("SELECT COUNT(*) FROM reservations WHERE room_id = ? AND organization_id = ? AND status = 'CHECKED_IN'")
                .params(roomId, TenantContext.id()).query(Long.class).single() > 0;
    }

    private void requireCurrency(String code) {
        if (!settings.lock().currencyCode().equals(code)) {
            throw Errors.conflict("CURRENCY_CHANGED", "The hotel's currency has changed. Reload and try again");
        }
    }

    private void requireUsableType(long roomTypeId) {
        boolean usable = jdbc.sql("SELECT active FROM room_types WHERE id = ? AND organization_id = ?")
                .params(roomTypeId, TenantContext.id())
                .query(Boolean.class).optional().orElse(false);
        if (!usable) throw Errors.badRequest("ROOM_TYPE_UNAVAILABLE", "Choose an active room type");
    }

    private static RuntimeException duplicate() {
        return Errors.conflict("DUPLICATE_ROOM_NUMBER", "A room with this number already exists");
    }
}
