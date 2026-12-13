# Implementation plan

## Sources inspected (originals are never modified)

| Project | Stack | What Royal takes |
|---|---|---|
| `guest` | Spring Boot 4.1 / Java 21, Spring JDBC (`JdbcClient`), Flyway V1-V6 (Royal continues to V13), MySQL 8, session-token auth, enum `Role`/`Permission`, interceptor `@Requires` | Whole hotel domain: rooms, guests, reservations, check-in/out, payments (Stripe, MyFatoorah), charges, reports, portal, audit |
| `guest_dashboard` | Flutter web, Provider, `web/config.json` for the API URL, EN/AR + RTL, theme in `lib/theme/brand.dart` | Admin app, becomes `royal_admin` |
| `wizard` | Same stack. `organizations` table (id, slug); every table carries `organization_id`; super admin = org 0 sending `X-Organization-Id`; `PrimaryCompany` = first company (exempt); `Deployment` single/multi tenant; DB roles; subscription tables V23 (plans, settings, subscriptions, payments, periods, events); `SubscriptionRules`, `SubscriptionService` | Tenant model, company admin API, RBAC, plans and limits |
| `waha_platform` | Flutter Android; `scripts/build_release.sh <env>` bumps version via `tool/bump_version.py` then builds with `--dart-define-from-file=config/<env>.json`; `config/*.example.json`; `ConnectionSettings` (custom URL persisted), `ConnectionSwitcher` (test + sign in on a separate client before switching), `ConnectionGateOverlay` (blocking retry popup, backoff 10s to 5min) | Build/deploy workflow and runtime server URL |

## Decisions

1. **Isolation by `organization_id` column** (shared schema), as in Wizard. See adr/0001.
2. **Owner company** = lowest `organizations.id`, exempt from subscriptions (Wizard's `PrimaryCompany`). Super admin is an org-less user (org 0) in the owner company's staff, as in Wizard.
3. **Guest migrations are kept** (V1-V6 untouched). Tenancy arrives as new migrations (V7+) that add `organization_id`, back-fill existing rows to a default owner company, then add NOT NULL and FKs, so a Guest database upgrades in place.
4. **Dashboard is Flutter web**, so "server URL after deployment" is solved there with a user-saved override (browser local storage) above `config.json`, using Waha's validate-then-switch and connection-gate pattern.
5. **Identity**: "Royal Court" theme (midnight blue, crimson, silver), separate from Guest's green and brass.
6. Ports: API 8086, MySQL 3312, portal 8001, payment return page 8002.

## Phases

| # | Phase | Result | State |
|---|---|---|---|
| 0 | Clone + rename (`royal`, `royal_admin`), ports | Guest's tests pass unchanged under the new names (API 129 tests, dashboard 109) | done |
| 1 | Tenancy schema (V7) | organizations, organization_id everywhere, backfill, per-company unique keys | done |
| 2 | Tenant context, queries scoped | `TenantContext`, every repository filtered, support header | done |
| 3 | Company management and registration | `/api/platform/companies`, `/api/companies/register`, owner company rule | done |
| 4 | Roles and permissions | SUPER_ADMIN added to the fixed role set; custom roles deferred (ADR 0004) | partly done |
| 5 | Subscriptions (V8) | plans, trial, grace, restriction, suspension, room and staff limits, recorded payments | done |
| 6 | Isolation and authorization tests | `TenantIsolationTest` (15 cases) | done |
| 7 | royal_admin screens | company code at sign-in, register hotel, Companies and Plans, Subscription tab, AR/EN | done |
| 8 | Runtime server address | saved address, validate-then-switch, retry with backoff, tests | done |
| 9 | Build and deploy scripts | `build_release.sh`, `build_debug.sh`, `bump_version.py`, `config/*.json` | done |
| 10 | Royal identity | midnight blue, crimson, crown mark, new icons | done |
| 11 | specs/ | 01 to 09 and ADRs 0001 to 0006 | done, keep current |
| 12 | Photos and service catalog (V9) | room type, catalog and hotel photos on disk; catalog CRUD; `MANAGE_CATALOG`; guest catalog | done |
| 13 | Guest flow | public hotel directory and page, offers by date, guest invoice, Arabic charge text, cancellation reason codes (V10) | done |
| 14 | Platform and subscription details | `createdAt`, `trialEndsOn`, backdated payments, own plan prices and payments | done |
| 15 | Bilingual staff names (V11) | `fullNameEn/Ar` on users, reservations, payments and charges | done |
| 16 | Admin bootstrap and recovery | `BootstrapAdmin` (empty database only), `scripts/admin-create.sh`, `scripts/admin-reset.sh` | built; scripts not yet exercised end to end |
| 17 | Hotel branding (V12, V13) | logo, accent colour, theme, navigation layout, returned at login and on public pages | done |

## Known gaps and next steps

- Custom roles per company (Wizard has them); Royal uses the fixed set.
- Plan limit check is not row-locked: two simultaneous requests can both take the last place.
- Payment gateway keys are server-wide, so online payments are owner-company only (ADR 0005).
- Subscription payments are recorded by hand; no online billing.
- The portal and payment-return page do not yet know about company codes beyond what guest sign-up sends.
- Docker compose, nginx and a browser run of the new screens were not exercised end to end in this session.
