# Subscription plans and billing

Adapted from Wizard's subscription design and simplified to what a hotel needs. Enforced when `SUBSCRIPTIONS_ENABLED=true` (default).

## Plans

Starting values seeded by V8 (not researched; edit in the Companies > Plans tab or `PUT /api/platform/plans/{id}`):

| Plan | Monthly | Annual | Rooms | Staff accounts |
|---|---:|---:|---:|---:|
| Starter | SAR 199 | SAR 2,030 | 10 | 3 |
| Business | SAR 599 | SAR 6,110 | 40 | 15 |
| Enterprise | agreed | agreed | no limit | no limit |

A company keeps its **own copy** of the limits, so editing a plan never changes a running subscription. The platform
admin may give one company different limits (`PUT /api/platform/companies/{id}/subscription`).

## States (worked out from dates; no nightly job)

| State | When | Effect |
|---|---|---|
| EXEMPT | the owner company, or subscriptions switched off | no limits, no expiry |
| TRIAL | before the trial ends (14 days, Business limits) | everything works |
| ACTIVE | inside a paid period | everything works |
| GRACE | up to 7 days after the end | everything works |
| RESTRICTED | after grace | cannot add or re-enable rooms or staff; everything else works |
| SUSPENDED | set by the platform admin | reads work, every write is refused |

Refusals: `PLAN_LIMIT_REACHED` (409), `SUBSCRIPTION_RESTRICTED` (403), `SUBSCRIPTION_SUSPENDED` (403).
Nothing is deleted because of a subscription.

## Billing

Payments are made outside Royal; the platform admin records them (`POST /api/platform/companies/{id}/payments`).
Paying before the end continues from the end date; paying late starts today. A payment is never edited: the latest one
can be reversed (a negative row is added, `paid_until` returns to its previous value). Online or recurring billing is not built.

Assigning a plan may set the trial's last day (`trialEndsOn`). A payment may be backdated with `periodStart` (the
period then runs from that day). A company reads its own plan, prices, currency and payment history with
`GET /api/subscription`; the platform's company list also shows when each company was created (`createdAt`).

## Limits counted

Rooms: active rooms. Staff: active users who are not guests. Re-activating counts as adding.
Known gap: two simultaneous requests could both take the last place; a row lock on `company_subscriptions` would close it.
