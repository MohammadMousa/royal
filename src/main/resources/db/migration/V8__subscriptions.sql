-- Plans and each company's subscription. The owner company has no row and is never charged.
-- A subscription keeps its own copy of the limits, so editing a plan never changes a running one.
CREATE TABLE subscription_plans (
    id                  BIGINT       NOT NULL AUTO_INCREMENT PRIMARY KEY,
    code                VARCHAR(30)  NOT NULL,
    name_en             VARCHAR(80)  NOT NULL,
    name_ar             VARCHAR(80)  NULL,
    monthly_price_minor BIGINT       NULL,
    annual_price_minor  BIGINT       NULL,
    currency            CHAR(3)      NOT NULL DEFAULT 'SAR',
    -- NULL means no limit.
    room_limit          INT          NULL,
    staff_limit         INT          NULL,
    offered             BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at          TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    CONSTRAINT uq_plan_code UNIQUE (code),
    CONSTRAINT ck_plan_limits CHECK ((room_limit IS NULL OR room_limit > 0) AND (staff_limit IS NULL OR staff_limit > 0))
);

INSERT INTO subscription_plans (code, name_en, name_ar, monthly_price_minor, annual_price_minor, room_limit, staff_limit) VALUES
    ('starter',    'Starter',    'المبتدئ',  19900,  203000, 10, 3),
    ('business',   'Business',   'الأعمال',  59900,  611000, 40, 15),
    ('enterprise', 'Enterprise', 'المؤسسات', NULL,   NULL,   NULL, NULL);

CREATE TABLE company_subscriptions (
    organization_id BIGINT       NOT NULL PRIMARY KEY,
    plan_id         BIGINT       NULL,
    billing         VARCHAR(10)  NOT NULL DEFAULT 'MONTHLY',
    trial_ends_on   DATE         NULL,
    paid_until      DATE         NULL,
    room_limit      INT          NULL,
    staff_limit     INT          NULL,
    cancelled       BOOLEAN      NOT NULL DEFAULT FALSE,
    suspended       BOOLEAN      NOT NULL DEFAULT FALSE,
    suspended_reason VARCHAR(300) NULL,
    updated_at      TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    CONSTRAINT fk_sub_org FOREIGN KEY (organization_id) REFERENCES organizations (id),
    CONSTRAINT fk_sub_plan FOREIGN KEY (plan_id) REFERENCES subscription_plans (id),
    CONSTRAINT ck_sub_billing CHECK (billing IN ('MONTHLY', 'ANNUAL'))
);

-- Payments are made outside Royal and recorded by the platform admin. Never edited: a mistake is reversed.
CREATE TABLE subscription_payments (
    id              BIGINT       NOT NULL AUTO_INCREMENT PRIMARY KEY,
    organization_id BIGINT       NOT NULL,
    plan_id         BIGINT       NULL,
    billing         VARCHAR(10)  NOT NULL,
    amount_minor    BIGINT       NOT NULL,
    currency        CHAR(3)      NOT NULL,
    paid_on         DATE         NOT NULL,
    period_start    DATE         NOT NULL,
    period_end      DATE         NOT NULL,
    reference       VARCHAR(100) NULL,
    note            VARCHAR(300) NULL,
    reverses_id     BIGINT       NULL,
    previous_paid_until DATE     NULL,
    recorded_by     BIGINT       NOT NULL,
    created_at      TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    CONSTRAINT fk_subpay_org FOREIGN KEY (organization_id) REFERENCES organizations (id),
    CONSTRAINT fk_subpay_user FOREIGN KEY (recorded_by) REFERENCES users (id),
    CONSTRAINT uq_subpay_reverses UNIQUE (reverses_id),
    KEY idx_subpay_org (organization_id, paid_on)
);
