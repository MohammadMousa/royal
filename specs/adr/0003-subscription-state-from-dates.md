# ADR 0003: Subscription state is computed from dates

Status: accepted (as in Wizard). No scheduler: state is derived when asked from `trial_ends_on`, `paid_until`, the
grace length and the `suspended` flag. Fewer moving parts and no missed-job failure mode. A company keeps its own copy of
the limits so plan edits never change running subscriptions. Payments are recorded by hand and never edited, only reversed.
