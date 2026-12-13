# ADR 0002: The first company is the owner company

Status: accepted. Same concept as Wizard's `PrimaryCompany`.

Decision: the owner company is the one with the lowest `organizations.id`. It has no subscription row, is never
restricted, cannot be switched off, and is the only place a `SUPER_ADMIN` can exist. A fresh install creates company 1
(`owner`) in migration V7 and the first account (`ADMIN_USERNAME`) as its SUPER_ADMIN. An upgraded Guest database
becomes company 1 and its oldest manager is promoted.

Differences from Wizard: Wizard's super admin has organization 0 and must send `X-Organization-Id` to do anything inside a
company. Royal's SUPER_ADMIN belongs to the owner company (it is also that hotel's manager) and sends the header only to
support another company. This keeps the owner company usable as an ordinary hotel without a second account.
