# ADR 0004: Fixed roles per company for now

Status: accepted, to revisit. Guest's enum roles are kept in every company, plus SUPER_ADMIN. Wizard's custom roles table
is not ported: it would change every permission check and the dashboard's user screens, and hotels in scope fit the
five staff roles. The permission set is already an enum, so custom roles can be added later as a table mapping role name to
permissions without changing the `@Requires` checks.
