# Database architecture and ERD

MySQL 8, Flyway migrations in `src/main/resources/db/migration`:

| Migration | Content |
|---|---|
| V1 to V6 | Guest's schema, unchanged: users, sessions, audit, settings, rooms, guests, reservations, check-in/out, payments, charges |
| V7 `tenancy` | `organizations`; `organization_id` on every business table; company 1 created from the existing hotel; unique keys become per company; `hotel_settings` one row per company; `SUPER_ADMIN` role; the oldest manager of an upgraded database is promoted |
| V8 `subscriptions` | `subscription_plans`, `company_subscriptions`, `subscription_payments`; starter, business, enterprise seeded |
| V9 `images_and_catalog` | `media_files` (photos of room types, catalog items and the hotel; the file is on disk, the row makes it visible); `catalog_items` (menu, laundry, spa and so on, with prices); `room_types.description_en/ar` |
| V10 `arabic_text_and_reason_codes` | `charges.description_ar`; `reservations.cancel_reason_code` (screens translate the code; `cancel_reason` stays as a free-text note) |
| V11 `staff_names_en_ar` | `users.full_name_en`, `users.full_name_ar`; `full_name` stays as the fallback for older clients |
| V12 `hotel_branding` | `hotel_settings.accent_color` (`#RRGGBB`); `media_files.owner_type` also allows `HOTEL_LOGO` |
| V13 `theme_and_layout` | `hotel_settings.theme_key`, `hotel_settings.nav_layout` (`sidebar`, `top`, `rail`) |

An existing Guest database upgrades in place: all rows go to company 1 (code `owner`) and nothing is lost.

```mermaid
erDiagram
  organizations ||--o{ users : has
  organizations ||--|| hotel_settings : configures
  organizations ||--o{ room_types : has
  organizations ||--o{ rooms : has
  organizations ||--o{ guests : has
  organizations ||--o{ reservations : has
  organizations ||--o{ payments : has
  organizations ||--o{ payment_links : has
  organizations ||--o{ charges : has
  organizations ||--o{ audit_log : has
  organizations ||--o{ catalog_items : sells
  organizations ||--o{ media_files : stores
  organizations ||--o| company_subscriptions : "owner has none"
  organizations ||--o{ subscription_payments : records
  subscription_plans ||--o{ company_subscriptions : "default for"
  room_types ||--o{ rooms : types
  room_types ||--o{ media_files : "up to 4 photos"
  catalog_items ||--o| media_files : "one photo"
  catalog_items |o--o{ charges : "priced from"
  guests ||--o{ reservations : books
  rooms ||--o{ reservations : holds
  reservations ||--o{ payments : paid_by
  reservations ||--o{ charges : extras
  reservations ||--o{ payment_links : online
  users ||--o{ user_sessions : signs_in
  users |o--o| guests : "GUEST account"
```

## Rules the schema enforces

- `organization_id` is `NOT NULL` with a foreign key on every business table.
- Unique per company: `users(organization_id, username)`, `rooms(organization_id, room_number)`,
  `room_types(organization_id, name_en)`, `reservations(organization_id, reservation_number)`,
  `payments/charges(organization_id, request_key)`.
- One room cannot hold two checked-in guests (`uq_res_one_guest_per_room`), as in Guest.
- A photo's file name is unique across the system, and a photo is served only through its `media_files` row, so a name
  from another company never resolves. Files live under `MEDIA_DIR/<organization_id>/`.
- Catalog items are unique per company, category and English name; a price is above zero.
- Payments are insert-only; a mistake is corrected by a refund or reversal row.

## Rules the code enforces

A foreign key does not say that a booking's guest and room belong to the booking's company. The code checks it:
rooms are loaded through company-filtered queries, guests through `requireGuest`, room types through `requireUsableType`.
Tests in `TenantIsolationTest` cover these.
