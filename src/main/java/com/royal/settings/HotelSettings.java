package com.royal.settings;

import java.time.LocalDate;

/** {@code today} is the current date in the hotel's time zone, whatever the browser's clock says. */
public record HotelSettings(String hotelNameEn, String hotelNameAr, String currencyCode, int currencyDecimals,
                            String timeZone, int version, LocalDate today,
                            String coverImageUrl, String logoUrl, String accentColor, String themeKey, String navLayout) {}
