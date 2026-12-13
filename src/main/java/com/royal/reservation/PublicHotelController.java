package com.royal.reservation;

import com.royal.auth.PublicEndpoint;
import com.royal.common.Errors;
import com.royal.media.MediaService;
import com.royal.room.RoomRepository;
import com.royal.settings.SettingsRepository;
import com.royal.subscription.SubscriptionService;
import com.royal.tenant.Organizations;
import com.royal.tenant.TenantContext;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;
import org.springframework.web.bind.annotation.*;

/**
 * A hotel's public page, found by its company code: what a guest sees before signing up. Nothing here is
 * private: names, a cover photo, the kinds of room with photos and a starting price, and what is free for
 * given dates. A switched-off or suspended hotel is not listed and answers 404.
 */
@RestController
@RequestMapping("/api/public/hotels")
public class PublicHotelController {
    public record Summary(String companyCode, String nameEn, String nameAr, String currencyCode, int currencyDecimals,
                          String coverImageUrl, String logoUrl, String accentColor, String themeKey, String navLayout, Long fromPriceMinor, int roomTypes) {}

    public record RoomTypeCard(long roomTypeId, String nameEn, String nameAr, String descriptionEn,
                               String descriptionAr, int maxCapacity, long fromPriceMinor, int rooms, String imageUrl,
                               List<String> imageUrls) {}

    public record Page(Summary hotel, List<RoomTypeCard> roomTypes) {}

    private final Organizations organizations;
    private final SubscriptionService subscriptions;
    private final SettingsRepository settings;
    private final RoomRepository rooms;
    private final PortalController portal;

    PublicHotelController(Organizations organizations, SubscriptionService subscriptions, SettingsRepository settings,
                          RoomRepository rooms, PortalController portal) {
        this.organizations = organizations;
        this.subscriptions = subscriptions;
        this.settings = settings;
        this.rooms = rooms;
        this.portal = portal;
    }

    /** Hotels guests may sign up with; {@code q} filters by name or code. */
    @PublicEndpoint
    @GetMapping
    List<Summary> list(@RequestParam(required = false) String q) {
        String term = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
        return organizations.findAll().stream()
                .filter(Organizations.Company::active)
                .map(c -> in(c, () -> summary(c)))
                .filter(java.util.Objects::nonNull)
                .filter(s -> term.isEmpty() || s.companyCode().contains(term)
                        || s.nameEn().toLowerCase(Locale.ROOT).contains(term)
                        || s.nameAr() != null && s.nameAr().contains(term))
                .toList();
    }

    @PublicEndpoint
    @GetMapping("/{code}")
    Page one(@PathVariable String code) {
        var company = organizations.findBySlug(code).filter(Organizations.Company::active)
                .orElseThrow(Errors::notFound);
        return in(company, () -> {
            var summary = summary(company);
            if (summary == null) throw Errors.notFound();
            var cards = new LinkedHashMap<Long, List<RoomRepository.Room>>();
            rooms.find(null, null, false).forEach(r -> cards.computeIfAbsent(r.roomTypeId(), k -> new java.util.ArrayList<>()).add(r));
            return new Page(summary, cards.values().stream().map(PublicHotelController::card).toList());
        });
    }

    /** The same offers a signed-in guest would see, for these dates. */
    @PublicEndpoint
    @GetMapping("/{code}/offers")
    List<PortalController.Offer> offers(@PathVariable String code, @RequestParam LocalDate checkIn,
                                        @RequestParam LocalDate checkOut) {
        var company = organizations.findBySlug(code).filter(Organizations.Company::active)
                .orElseThrow(Errors::notFound);
        return in(company, () -> {
            if (summary(company) == null) throw Errors.notFound();
            return portal.offers(checkIn, checkOut);
        });
    }

    private Summary summary(Organizations.Company c) {
        if (subscriptions.summary(c.id()).state() == SubscriptionService.State.SUSPENDED) return null;
        var hotel = settings.get();
        var active = rooms.find(null, null, false);
        return new Summary(c.slug(), hotel.hotelNameEn(), hotel.hotelNameAr(), hotel.currencyCode(),
                hotel.currencyDecimals(), hotel.coverImageUrl(), hotel.logoUrl(), hotel.accentColor(), hotel.themeKey(), hotel.navLayout(),
                active.stream().mapToLong(RoomRepository.Room::defaultPriceMinor).min().stream().boxed().findFirst().orElse(null),
                (int) active.stream().map(RoomRepository.Room::roomTypeId).distinct().count());
    }

    private static RoomTypeCard card(List<RoomRepository.Room> list) {
        var first = list.getFirst();
        return new RoomTypeCard(first.roomTypeId(), first.roomTypeNameEn(), first.roomTypeNameAr(),
                first.roomTypeDescriptionEn(), first.roomTypeDescriptionAr(),
                list.stream().mapToInt(RoomRepository.Room::capacity).max().orElse(1),
                list.stream().mapToLong(RoomRepository.Room::defaultPriceMinor).min().orElse(0), list.size(),
                first.imageUrl(), first.imageUrls());
    }

    private <T> T in(Organizations.Company company, Supplier<T> work) {
        TenantContext.set(company.id());
        try {
            return work.get();
        } finally {
            TenantContext.clear();
        }
    }
}
