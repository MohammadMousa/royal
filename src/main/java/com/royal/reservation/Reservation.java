package com.royal.reservation;

import java.time.Instant;
import java.time.LocalDate;

public record Reservation(long id, String reservationNumber, long guestId, String guestName, String guestPhone,
                          long roomId, String roomNumber, LocalDate checkIn, LocalDate checkOut, long nights,
                          long nightlyRateMinor, long totalMinor, ReservationStatus status, String notes,
                          String cancelReason, Instant cancelledAt, String cancelledBy, String createdBy,
                          Instant createdAt, Instant updatedAt, int version, Stayed stayed, Money money,
                          String source, String approval, String approvedBy, long roomTypeId, String roomTypeNameEn,
                          String roomTypeNameAr, String imageUrl, java.util.List<String> imageUrls,
                          String cancelReasonCode, Names names) {

    /** Staff names in both languages, next to the older single-name fields. Null where nobody did it. */
    public record Names(String createdByEn, String createdByAr, String cancelledByEn, String cancelledByAr,
                        String approvedByEn, String approvedByAr) {}

    /** The room type's photos, the cover first. */
    public Reservation withImages(java.util.List<com.royal.media.MediaService.Image> images) {
        var urls = images.stream().map(com.royal.media.MediaService.Image::url).toList();
        return new Reservation(id, reservationNumber, guestId, guestName, guestPhone, roomId, roomNumber, checkIn,
                checkOut, nights, nightlyRateMinor, totalMinor, status, notes, cancelReason, cancelledAt, cancelledBy,
                createdBy, createdAt, updatedAt, version, stayed, money, source, approval, approvedBy, roomTypeId,
                roomTypeNameEn, roomTypeNameAr, urls.isEmpty() ? null : urls.getFirst(), urls, cancelReasonCode, names);
    }

    /**
     * From the ledger; a negative balance means money is owed back to the guest. The charge includes
     * {@code extrasMinor}, the room service, laundry and other additions to the bill.
     */
    public record Money(long chargeMinor, long paidMinor, long balanceMinor, long extrasMinor) {}

    /** An online booking the hotel has not approved yet. It holds the room but cannot be checked in. */
    public boolean awaitingApproval() {
        return "PENDING".equals(approval) && status == ReservationStatus.RESERVED;
    }

    /**
     * What happened at the desk; every field is null until it happens. The "Local" times are the
     * hotel's wall clock, as yyyy-MM-dd HH:mm. The final figures are set at check-out.
     */
    public record Stayed(Instant checkedInAt, String checkedInLocal, String checkedInBy, Instant checkedOutAt,
                         String checkedOutLocal, String checkedOutBy, Integer chargedNights,
                         Long finalTotalMinor, String checkedInByEn, String checkedInByAr, String checkedOutByEn,
                         String checkedOutByAr) {}
}
