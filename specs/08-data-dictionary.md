# Data dictionary

Columns shared by every business table: `organization_id BIGINT NOT NULL` (FK to `organizations.id`).
Money columns end in `_minor` (smallest currency unit). Timestamps are UTC, `TIMESTAMP(6)`.

## New in Royal

| Table.column | Type | Meaning |
|---|---|---|
| organizations.slug | varchar(40), unique | Company code typed at sign-in |
| organizations.active | boolean | False: its users cannot sign in |
| subscription_plans.code | varchar(30), unique | starter, business, enterprise |
| subscription_plans.room_limit / staff_limit | int null | null = unlimited |
| subscription_plans.monthly_price_minor / annual_price_minor | bigint null | null = agreed |
| company_subscriptions.organization_id | PK | One row per non-owner company; the owner has none |
| company_subscriptions.trial_ends_on | date | Last day of the trial |
| company_subscriptions.paid_until | date | Last day of the paid period |
| company_subscriptions.room_limit / staff_limit | int null | The company's own copy of its limits |
| company_subscriptions.cancelled | boolean | No renewal; runs to its end date |
| company_subscriptions.suspended | boolean | Writes refused |
| subscription_payments.period_start / period_end | date | Days the payment covers |
| subscription_payments.reverses_id | bigint null, unique | Set on a reversal row; points at the payment undone |
| subscription_payments.previous_paid_until | date null | What `paid_until` was before this payment |
| users.role | varchar | SUPER_ADMIN, ADMIN, RECEPTIONIST, EMPLOYEE, VIEWER, GUEST |
| hotel_settings.organization_id | PK | One settings row per company (was a single row) |
| organizations.created_at | timestamp | When the company was created; shown in the platform's company list |
| company_subscriptions.trial_ends_on | date | Can be set when a plan is assigned (`trialEndsOn`) |
| subscription_payments.period_start | date | A payment may be backdated: the period then starts on this day, not today |
| media_files.owner_type | varchar | ROOM_TYPE (up to 4 photos, first is the cover), CATALOG_ITEM (1), HOTEL (cover, 1), HOTEL_LOGO (square logo, 1) |
| media_files.file_name | varchar(60), unique | Random name on disk; the type (JPEG, PNG, WebP) is decided from the file's first bytes, max 5 MB |
| catalog_items.category | varchar | ROOM_SERVICE, RESTAURANT, MINIBAR, LAUNDRY, SPA, TRANSPORT, OTHER |
| catalog_items.name_en / name_ar, description_en / description_ar | varchar | Shown to staff and, in the portal, to guests |
| catalog_items.price_minor | bigint | Above zero |
| catalog_items.active | boolean | Inactive items are hidden from staff pickers and the portal |
| room_types.description_en / description_ar | varchar(500) null | Short text shown to guests next to the photos |
| charges.description_ar | varchar(200) null | Arabic wording of a bill addition (the catalog item's Arabic name) |
| charges.catalog_item_id (API field `catalogItemId`) | request only | A charge may name the catalog item it came from; the item's name and price become the charge |
| reservations.cancel_reason_code | varchar(30) null | GUEST_ONLINE, PLANS_CHANGED, FOUND_ALTERNATIVE, FLIGHT_CANCELLED, BOOKED_BY_MISTAKE, FAMILY_EMERGENCY, MEETING_POSTPONED |
| users.full_name_en / full_name_ar | varchar(150) null | Staff name in each language; `fullName` is the old single field |
| hotel_settings.accent_color | char(7) null | `#RRGGBB`; the dashboard's accent for this hotel |
| hotel_settings.theme_key | varchar(30) null | Dashboard theme: classic (null), ocean, sand, rose, midnight, forest; the API also accepts a `-light` or `-dark` suffix |
| hotel_settings.nav_layout | varchar(10) null | sidebar (null), top, rail |

## Inherited from Guest (unchanged meaning)

`users`, `user_sessions` (token hash only), `audit_log`, `room_types`, `rooms` (status CLEAN/DIRTY/MAINTENANCE),
`guests`, `reservations` (status RESERVED/CHECKED_IN/CHECKED_OUT/CANCELLED; source DESK/ONLINE),
`payments` (type PAYMENT/REFUND/REVERSAL, insert-only), `payment_links`, `charges`.
Details of each are in the migration files V1 to V6; later changes are in V9 to V13 (see 03).

## Error codes added

COMPANY_REQUIRED, COMPANY_NOT_FOUND, COMPANY_CODE_TAKEN, INVALID_COMPANY_CODE, OWNER_COMPANY, PLAN_CODE_TAKEN,
PLAN_LIMIT_REACHED, SUBSCRIPTION_RESTRICTED, SUBSCRIPTION_SUSPENDED, ONLY_LAST_PAYMENT, INVALID_BILLING, INVALID_ORGANIZATION,
IMAGE_LIMIT, EMPTY_FILE, FILE_TOO_LARGE, UNSUPPORTED_IMAGE, INVALID_ORDER, INVALID_THEME, INVALID_NAV_LAYOUT.

## Where a hotel's look is returned

`logoUrl`, `accentColor`, `themeKey` and `navLayout` (null = defaults) come back in the login and `/me` profile, in
`GET /api/settings`, and in `hotel.*` on `GET /api/public/hotels` and `/{code}`. URLs of photos are relative
(`/api/media/{companyId}/{file}`). Edit with `PUT /api/settings/branding` (all three values replaced together, null
clears) and `PUT`/`DELETE /api/settings/logo`.
