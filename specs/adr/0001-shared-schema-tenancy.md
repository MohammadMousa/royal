# ADR 0001: Shared schema with `organization_id`

Status: accepted

Context: Wizard isolates companies with an `organization_id` column on every table and one MySQL database. Guest uses plain SQL through `JdbcClient`, so there is no ORM filter to lean on.

Decision: Same model as Wizard. A request-scoped `TenantContext` is set by the access interceptor from the session's user. Repositories take the organization id explicitly in every query; there is no implicit global filter.

Consequences: Simple operations and backups; isolation depends on every query including the column, so tests must cover each controller with two tenants (phase 6). Unique keys that were global in Guest (room number, reservation number, guest identification, username) become per-company.
