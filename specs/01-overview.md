# Royal: overview and requirements

Royal is a multi-tenant SaaS for hotel management. One server runs many hotels (companies). The first company
registered is the **owner company**: it operates the platform and is never charged. Every other company is an
independent tenant on a subscription plan.

## Where it comes from

| Part | Source project (not modified) | What was taken |
|---|---|---|
| Hotel domain: rooms, guests, reservations, check-in/out, payments (Stripe, MyFatoorah), charges, reports, guest portal, audit | `guest`, `guest_dashboard` | Whole implementation, renamed `royal` (API) and `royal_admin` (Flutter web) |
| Companies, owner company, super admin, plans, limits, states | `wizard` | Model and rules, rebuilt on Royal's JDBC code (see 04, 06) |
| Build and release scripts, version bump, config files, runtime server address and connection gate | `waha_platform` | `scripts/build_release.sh`, `tool/bump_version.py`, `config/*.json`, validate-then-switch server address, retry with backoff |

## Functional requirements

1. All Guest hotel features, unchanged for a single hotel (an upgraded Guest database becomes the owner company).
2. Companies: register, switch off, support access by the platform admin.
3. Isolation: a company never reads or changes another company's data (04).
4. Roles and permissions per user (05); the platform role is separate from the hotel manager role.
5. Plans, trial, grace, restriction, suspension, room and staff limits, recorded payments (06).
6. The dashboard connects to a server chosen at run time, saved on the device, changeable without a build (09).
7. Arabic and English, right-to-left layout.

## Non-functional requirements

- Java 21 / Spring Boot 4.1 / MySQL 8; Flutter web. Ports: API 8086, MySQL 3312, portal 8001, payment return page 8002.
- Money in minor units; timestamps UTC; reservation days in the hotel's own time zone.
- Default deny: a controller method without an access annotation is refused to everyone.
- Automated tests start their own MySQL (`mvn test`, needs Docker); `flutter test` for the dashboard.

## Out of scope for now

Custom per-company roles (the six built-in roles apply in every company; see ADR 0004), online/recurring billing of
subscriptions, a separate database per company, per-company payment gateway keys (ADR 0005).
