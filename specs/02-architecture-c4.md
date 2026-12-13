# System architecture (C4)

## Level 1: context

```mermaid
C4Context
  Person(staff, "Hotel staff", "Manager, reception, employees, viewers")
  Person(guest, "Hotel guest", "Books online from the portal")
  Person(owner, "Platform owner", "SUPER_ADMIN of the owner company")
  System(royal, "Royal", "Multi-tenant hotel management SaaS")
  System_Ext(stripe, "Stripe", "Card payments")
  System_Ext(mf, "MyFatoorah", "Card payments")
  Rel(staff, royal, "Runs the hotel")
  Rel(guest, royal, "Books and pays")
  Rel(owner, royal, "Manages companies, plans, subscriptions")
  Rel(royal, stripe, "Payment links, status")
  Rel(royal, mf, "Payment links, status")
```

## Level 2: containers

```mermaid
C4Container
  Person(user, "User")
  Container(admin, "royal_admin", "Flutter web, nginx :8001", "Dashboard and guest portal. API address from device storage, config.json or build setting")
  Container(api, "royal", "Spring Boot 4.1 :8086", "REST API, tenant context, RBAC, subscriptions")
  ContainerDb(db, "MySQL 8 :3312", "Flyway V1..", "One schema, every table carries organization_id")
  Container(ret, "payment-return", "nginx :8002", "Static page where a guest lands after paying")
  Rel(user, admin, "HTTPS")
  Rel(admin, api, "JSON over HTTP, Bearer token, X-Organization-Id for support")
  Rel(api, db, "JDBC")
  Rel(user, ret, "Redirect from gateway")
```

## Level 3: API components

```mermaid
flowchart LR
  req[Request] --> AI[AccessInterceptor<br/>token, permission, company, suspension]
  AI --> TC[(TenantContext)]
  AI --> C[Controllers<br/>rooms, guests, reservations, payments, charges, reports]
  C --> R[Repositories / JdbcClient<br/>every query filtered by organization_id]
  C --> SS[SubscriptionService<br/>limits, state]
  C --> AU[AuditLog]
  PL[CompanyController<br/>SubscriptionController<br/>SUPER_ADMIN] --> SS
  REC[PaymentReconciler<br/>runs per company] --> TC
  R --> DB[(MySQL)]
```

Packages under `com.royal`: `auth` (sessions, roles, interceptor), `tenant` (context, companies), `subscription`,
`user`, `settings`, `room`, `guest`, `reservation`, `payment` (+ `gateway`), `charge`, `report`, `audit`, `common`.

## Level 4: a request

1. `AccessInterceptor` reads the Bearer token, loads the user, their company and whether it is switched on.
2. It checks the permission on the method (`@Requires`, `@SignedIn`, `@PublicEndpoint`).
3. It sets `TenantContext` to the user's company (or the one in `X-Organization-Id` for a SUPER_ADMIN).
4. A write by a suspended company is refused with `SUBSCRIPTION_SUSPENDED`.
5. The controller runs; every query reads `TenantContext.id()`. The context is cleared when the request ends.
