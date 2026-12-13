# ADR 0005: Online payment gateways for the owner company only

Status: accepted. The Stripe and MyFatoorah keys are server settings. If other companies could enable them, their guests'
money would reach the platform owner's gateway account. So the gateways report `configured = false` for every company but
the owner. Per-company keys (encrypted at rest) are the next step; until then other companies take payments at the desk.
