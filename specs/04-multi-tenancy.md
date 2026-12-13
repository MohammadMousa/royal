# Multi-tenancy and tenant isolation

Model: **shared database, shared schema, `organization_id` on every row** (ADR 0001), the same model as Wizard.

## Companies

- `organizations(id, slug, name_en, name_ar, active)`. The `slug` is the **company code** people type at sign-in.
- **Owner company** = the lowest `id` (`Organizations.ownerId()`), exactly Wizard's "first company" rule. It is never
  charged, has no subscription row, and cannot be switched off. Its `SUPER_ADMIN` runs the platform.
- Other companies come from self-registration (`POST /api/companies/register`, on by default; `SELF_REGISTRATION=false`
  turns it off) or from the platform admin (`POST /api/platform/companies`). Both create the company, its settings, its
  first manager (`ADMIN`) and a trial, in one transaction.

## How a request gets its company

| Request | Company comes from |
|---|---|
| Signed in | the user's own company (read from the database on every request) |
| Signed in, SUPER_ADMIN, with `X-Organization-Id` | that company (support). Anyone else sending it gets 403 |
| Sign-in, guest sign-up | `companyCode` in the body. With no code and exactly one company, that company. With several, 400 `COMPANY_REQUIRED` |
| Background payment checks | the company stored on each payment link |

An unknown or switched-off company code is answered exactly like a wrong password. Sign-in attempts are counted per
company and username, so a lock-out in one hotel cannot be aimed at another.

## How isolation is enforced

1. `TenantContext` (thread-local) is set by `AccessInterceptor` and cleared after the request. Reading it when unset
   throws, so a forgotten context fails loudly instead of leaking.
2. Every repository query includes `organization_id = ?` taken from `TenantContext`. Reports read reservations through
   a company-filtered view so every report built on it is scoped.
3. Updates by id also carry `organization_id`, so even a wrong id from another company changes nothing.
4. References between records are checked in code (see 03).
5. Gateway keys belong to the server, so online payments are offered to the owner company only (ADR 0005).

## What a developer must do

A new query on company data **must** filter by `TenantContext.id()` and a new insert **must** set `organization_id`.
Add a case to `TenantIsolationTest`: create the record in company A, then read it, change it and use it from company B.

## Public pages

`/api/public/hotels` and `/api/public/hotels/{code}` need no sign-in: each request sets the company from the code in the
path, reads only what a guest may see (names, cover, logo, accent, theme, layout, room types with photos, offers) and
clears it again. Photos are served by `/api/media/{companyId}/{file}` only if that company has a `media_files` row for
the file.

## Support access and suspension

A suspended company can sign in and read but every write returns 403 `SUBSCRIPTION_SUSPENDED` (the rule sits in the
interceptor, so no controller can forget it). A switched-off company cannot sign in and its sessions stop working.
