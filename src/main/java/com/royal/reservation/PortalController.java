package com.royal.reservation;

import com.royal.auth.CurrentUser;
import com.royal.auth.Permission;
import com.royal.auth.Requires;
import com.royal.common.ApiException;
import com.royal.common.Errors;
import com.royal.room.RoomRepository;
import com.royal.settings.SettingsRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.*;

/**
 * What a guest sees after signing up: the hotel's rooms for their dates, their own bookings, and
 * nothing else. A guest books a kind of room at its current price; the hotel picks the room number.
 */
@RestController
@RequestMapping("/api/portal")
public class PortalController {
    public record Hotel(String nameEn, String nameAr, String currencyCode, int currencyDecimals, LocalDate today,
                        String guestName, String phone, String email) {}

    /** Rooms of one type, capacity and price that are free for every night asked. */
    public record Offer(long roomTypeId, String nameEn, String nameAr, int capacity, long nightlyRateMinor,
                        long nights, long totalMinor, int roomsLeft, String description,
                        String imageUrl, List<String> imageUrls, String descriptionEn,
                        String descriptionAr) {}

    public record BookRequest(@NotNull Long roomTypeId, @NotNull @Min(1) Integer capacity,
                              @NotNull @Min(0) Long nightlyRateMinor, @NotNull LocalDate checkIn,
                              @NotNull LocalDate checkOut, @NotBlank String currencyCode,
                              @Size(max = 1000) String notes) {}

    public record CancelRequest(@NotNull Integer version) {}

    /** A guest's own booking: no staff names, no internal notes. */
    public record Stay(long id, String reservationNumber, String roomNumber, String roomTypeNameEn,
                       String roomTypeNameAr, LocalDate checkIn, LocalDate checkOut, long nights,
                       long nightlyRateMinor, long totalMinor, long extrasMinor, long chargeMinor, long paidMinor,
                       long balanceMinor, ReservationStatus status, boolean awaitingApproval, String cancelReason,
                       String cancelReasonCode, int version, String imageUrl, List<String> imageUrls) {}

    private final ReservationService service;
    private final ReservationRepository reservations;
    private final AvailabilityController availability;
    private final RoomRepository rooms;
    private final SettingsRepository settings;
    private final JdbcClient jdbc;

    PortalController(ReservationService service, ReservationRepository reservations,
                     AvailabilityController availability, RoomRepository rooms, SettingsRepository settings,
                     JdbcClient jdbc) {
        this.service = service;
        this.reservations = reservations;
        this.availability = availability;
        this.rooms = rooms;
        this.settings = settings;
        this.jdbc = jdbc;
    }

    @Requires(Permission.BOOK_ONLINE)
    @GetMapping("/hotel")
    Hotel hotel(@RequestAttribute(CurrentUser.ATTRIBUTE) CurrentUser user) {
        var hotel = settings.get();
        return jdbc.sql("SELECT g.full_name, g.phone, g.email FROM users u JOIN guests g ON g.id = u.guest_id "
                        + "WHERE u.id = ?")
                .param(user.id())
                .query((rs, i) -> new Hotel(hotel.hotelNameEn(), hotel.hotelNameAr(), hotel.currencyCode(),
                        hotel.currencyDecimals(), hotel.today(), rs.getString(1), rs.getString(2), rs.getString(3)))
                .optional()
                .orElseThrow(ApiException::forbidden);
    }

    @Requires(Permission.BOOK_ONLINE)
    @GetMapping("/offers")
    public List<Offer> offers(@RequestParam LocalDate checkIn, @RequestParam LocalDate checkOut) {
        requireFuture(checkIn);
        long nights = ChronoUnit.DAYS.between(checkIn, checkOut);
        record Key(long type, int capacity, long price) {}
        var groups = availability.bookable(checkIn, checkOut, null, null).stream()
                .collect(Collectors.groupingBy(r -> new Key(r.roomTypeId(), r.capacity(), r.defaultPriceMinor()),
                        LinkedHashMap::new, Collectors.toList()));
        return groups.values().stream()
                .map(list -> {
                    var room = list.getFirst();
                    return new Offer(room.roomTypeId(), room.roomTypeNameEn(), room.roomTypeNameAr(), room.capacity(),
                            room.defaultPriceMinor(), nights, Math.multiplyExact(nights, room.defaultPriceMinor()),
                            list.size(), list.stream().map(RoomRepository.Room::description)
                            .filter(d -> d != null && !d.isBlank()).findFirst().orElse(null),
                            room.imageUrl(), room.imageUrls(), room.roomTypeDescriptionEn(),
                            room.roomTypeDescriptionAr());
                })
                .sorted(Comparator.comparingLong(Offer::nightlyRateMinor).thenComparingInt(Offer::capacity))
                .toList();
    }

    /** Takes the first free room of the kind asked; if another booking just took it, tries the next. */
    @Requires(Permission.BOOK_ONLINE)
    @PostMapping("/reservations")
    @ResponseStatus(HttpStatus.CREATED)
    Stay book(@RequestAttribute(CurrentUser.ATTRIBUTE) CurrentUser user, @Valid @RequestBody BookRequest body) {
        long guestId = guestId(user);
        requireFuture(body.checkIn());
        var candidates = availability.bookable(body.checkIn(), body.checkOut(), body.roomTypeId(), null).stream()
                .filter(r -> r.capacity() == body.capacity() && r.defaultPriceMinor() == body.nightlyRateMinor())
                .toList();
        for (var room : candidates) {
            try {
                return stay(service.createOnline(user.id(), guestId, room.id(), body.checkIn(), body.checkOut(),
                        body.notes(), body.currencyCode()));
            } catch (ApiException e) {
                if (!e.code().equals("ROOM_NOT_AVAILABLE")) throw e;
            }
        }
        throw Errors.conflict("SOLD_OUT", "No room of this kind is free for these dates any more");
    }

    /** One booking with its bill: the room, each addition and each payment. This is the guest's invoice. */
    public record Line(String kind, String roomNumber, String descriptionEn, String descriptionAr, int quantity,
                       long unitPriceMinor, long amountMinor, LocalDate date) {}

    public record Receipt(String type, long amountMinor, String method, LocalDate date) {}

    public record Invoice(Stay stay, String hotelNameEn, String hotelNameAr, String currencyCode, int currencyDecimals,
                          String guestName, List<Line> lines, List<Receipt> payments) {}

    private static String nightsAr(int n) {
        return n == 1 ? "ليلة واحدة" : n == 2 ? "ليلتان" : n <= 10 ? n + " ليالٍ" : n + " ليلة";
    }

    @Requires(Permission.BOOK_ONLINE)
    @GetMapping("/reservations/{id}")
    Invoice invoice(@RequestAttribute(CurrentUser.ATTRIBUTE) CurrentUser user, @PathVariable long id) {
        var current = reservations.findById(id).orElseThrow(Errors::notFound);
        if (current.guestId() != guestId(user)) throw Errors.notFound();
        var hotel = settings.get();
        var stay = stay(current);
        var lines = new java.util.ArrayList<Line>();
        int nights = (int) stay.nights();
        if (stay.status() != ReservationStatus.CANCELLED) {
            lines.add(new Line("ROOM", stay.roomNumber(), "Room " + stay.roomNumber() + ", " + nights
                    + (nights == 1 ? " night" : " nights"), "غرفة " + stay.roomNumber() + "، " + nightsAr(nights),
                    nights, stay.nightlyRateMinor(), stay.totalMinor(), stay.checkIn()));
        }
        // The Arabic text of an addition is the catalog item of the same name, when the hotel has one.
        jdbc.sql("SELECT c.description, c.description_ar, c.quantity, c.unit_price_minor, "
                        + "c.amount_minor, c.charge_date FROM charges c "
                        + "WHERE c.reservation_id = ? AND c.organization_id = ? AND c.voided_at IS NULL ORDER BY c.id")
                .params(id, com.royal.tenant.TenantContext.id())
                .query((rs, i) -> new Line("CHARGE", null, rs.getString(1), rs.getString(2) == null ? rs.getString(1) : rs.getString(2),
                        rs.getInt(3), rs.getLong(4), rs.getLong(5), rs.getObject(6, LocalDate.class)))
                .list().forEach(lines::add);
        var payments = jdbc.sql("SELECT type, amount_minor, method, payment_date FROM payments "
                        + "WHERE reservation_id = ? AND organization_id = ? ORDER BY payment_date, id")
                .params(id, com.royal.tenant.TenantContext.id())
                .query((rs, i) -> new Receipt(rs.getString(1), rs.getLong(2), rs.getString(3),
                        rs.getObject(4, LocalDate.class)))
                .list();
        String guestName = jdbc.sql("SELECT full_name FROM guests WHERE id = ?").param(current.guestId())
                .query(String.class).single();
        return new Invoice(stay, hotel.hotelNameEn(), hotel.hotelNameAr(), hotel.currencyCode(),
                hotel.currencyDecimals(), guestName, lines, payments);
    }

    @Requires(Permission.BOOK_ONLINE)
    @GetMapping("/reservations")
    List<Stay> mine(@RequestAttribute(CurrentUser.ATTRIBUTE) CurrentUser user) {
        var filter = new ReservationRepository.Filter(null, guestId(user), null, null, null, null);
        var types = types();
        return reservations.search(filter, 100, 0).stream().map(r -> stay(r, types)).toList();
    }

    /** A guest may cancel a booking that has not started; the hotel handles anything already paid. */
    @Requires(Permission.BOOK_ONLINE)
    @PostMapping("/reservations/{id}/cancel")
    Stay cancel(@RequestAttribute(CurrentUser.ATTRIBUTE) CurrentUser user, @PathVariable long id,
                @Valid @RequestBody CancelRequest body) {
        var current = reservations.findById(id).orElseThrow(Errors::notFound);
        if (current.guestId() != guestId(user)) throw Errors.notFound();
        return stay(service.cancel(user.id(), id, "Cancelled online by the guest", "GUEST_ONLINE", body.version()));
    }

    private void requireFuture(LocalDate checkIn) {
        if (checkIn.isBefore(settings.get().today())) {
            throw Errors.badRequest("CHECK_IN_IN_PAST", "The check-in date has passed");
        }
    }

    private long guestId(CurrentUser user) {
        return jdbc.sql("SELECT guest_id FROM users WHERE id = ? AND guest_id IS NOT NULL")
                .param(user.id()).query(Long.class).optional().orElseThrow(ApiException::forbidden);
    }

    private java.util.Map<Long, RoomRepository.Room> types() {
        return rooms.find(null, null, true).stream()
                .collect(Collectors.toMap(RoomRepository.Room::id, Function.identity()));
    }

    private Stay stay(Reservation r) {
        return stay(r, types());
    }

    private static Stay stay(Reservation r, java.util.Map<Long, RoomRepository.Room> rooms) {
        var room = rooms.get(r.roomId());
        return new Stay(r.id(), r.reservationNumber(), r.roomNumber(), room == null ? null : room.roomTypeNameEn(),
                room == null ? null : room.roomTypeNameAr(), r.checkIn(), r.checkOut(), r.nights(),
                r.nightlyRateMinor(), r.stayed().finalTotalMinor() == null ? r.totalMinor()
                : r.stayed().finalTotalMinor(), r.money().extrasMinor(), r.money().chargeMinor(),
                r.money().paidMinor(), r.money().balanceMinor(), r.status(), r.awaitingApproval(),
                r.cancelReason(), r.cancelReasonCode(), r.version(), r.imageUrl(), r.imageUrls());
    }
}
