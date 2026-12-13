# Roles and permissions (RBAC)

Roles are the six from Guest plus the platform role. A user has one role. The server decides; the dashboard only shapes menus.

| Permission | SUPER_ADMIN | ADMIN | RECEPTIONIST | EMPLOYEE | VIEWER | GUEST |
|---|:-:|:-:|:-:|:-:|:-:|:-:|
| VIEW_OPERATIONS | x | x | x |  | x |  |
| VIEW_GUESTS, MANAGE_GUESTS | x | x | x |  |  |  |
| MANAGE_RESERVATIONS, CHECK_IN_OUT, MARK_ROOM_CLEAN | x | x | x |  |  |  |
| VIEW_PAYMENTS, RECORD_PAYMENTS | x | x | x |  |  |  |
| REVERSE_PAYMENTS, MANAGE_ROOMS, VIEW_REPORTS | x | x |  |  |  |  |
| MANAGE_USERS, MANAGE_SETTINGS, VOID_CHARGES | x | x |  |  |  |  |
| ADD_CHARGES | x | x | x | x |  |  |
| MANAGE_CATALOG (menu, laundry, spa prices and photos) | x | x |  |  |  |  |
| **MANAGE_COMPANIES** (platform) | x |  |  |  |  |  |
| **MANAGE_SUBSCRIPTIONS** (platform) | x |  |  |  |  |  |
| BOOK_ONLINE (own bookings only) |  |  |  |  |  | x |

(`Role.java` is the source; this table follows it.)

## Rules

- `SUPER_ADMIN` exists only in the owner company. Only a SUPER_ADMIN of the owner company can give or change that role (403 otherwise).
- A SUPER_ADMIN is also the owner company's manager, so it has every hotel permission there.
- A company's `ADMIN` has no platform permission, even in the owner company.
- Nobody can change their own role or deactivate themselves; the last active manager cannot be removed (row locks, READ COMMITTED).
- Guests sign up themselves (`/api/auth/sign-up`, with the hotel's company code) and only ever see their own bookings.
- Reading the catalog needs ADD_CHARGES (staff who add bill items); editing it needs MANAGE_CATALOG. Room type photos need
  MANAGE_ROOMS. The hotel's cover photo, logo, accent colour, theme and layout need MANAGE_SETTINGS.
- Photos and the public hotel pages (`/api/media/*`, `/api/public/hotels*`) need no sign-in; a suspended or switched-off
  hotel is not listed and answers 404.
- Default deny: a controller method with no `@Requires`, `@SignedIn` or `@PublicEndpoint` is refused to all.

## Not built yet

Wizard also lets a company define its own roles. Royal keeps the fixed role set in every company for now (ADR 0004).
