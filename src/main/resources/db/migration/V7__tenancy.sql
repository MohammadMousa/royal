-- Multi-tenancy: every hotel is a company (organization). An existing single-hotel database
-- becomes company 1, the owner (platform) company, with all its data untouched.
CREATE TABLE organizations (
    id         BIGINT       NOT NULL AUTO_INCREMENT PRIMARY KEY,
    slug       VARCHAR(40)  NOT NULL,
    name_en    VARCHAR(150) NOT NULL,
    name_ar    VARCHAR(150) NULL,
    active     BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    CONSTRAINT uq_org_slug UNIQUE (slug)
);

-- The first company is the owner. Its id is the lowest one, which is how the code finds it.
INSERT INTO organizations (id, slug, name_en, name_ar)
SELECT 1, 'owner', hotel_name_en, hotel_name_ar FROM hotel_settings WHERE id = 1;

ALTER TABLE users          ADD COLUMN organization_id BIGINT NULL;
ALTER TABLE hotel_settings ADD COLUMN organization_id BIGINT NULL;
ALTER TABLE room_types     ADD COLUMN organization_id BIGINT NULL;
ALTER TABLE rooms          ADD COLUMN organization_id BIGINT NULL;
ALTER TABLE guests         ADD COLUMN organization_id BIGINT NULL;
ALTER TABLE reservations   ADD COLUMN organization_id BIGINT NULL;
ALTER TABLE payments       ADD COLUMN organization_id BIGINT NULL;
ALTER TABLE payment_links  ADD COLUMN organization_id BIGINT NULL;
ALTER TABLE charges        ADD COLUMN organization_id BIGINT NULL;
ALTER TABLE audit_log      ADD COLUMN organization_id BIGINT NULL;

UPDATE users          SET organization_id = 1;
UPDATE hotel_settings SET organization_id = 1;
UPDATE room_types     SET organization_id = 1;
UPDATE rooms          SET organization_id = 1;
UPDATE guests         SET organization_id = 1;
UPDATE reservations   SET organization_id = 1;
UPDATE payments       SET organization_id = 1;
UPDATE payment_links  SET organization_id = 1;
UPDATE charges        SET organization_id = 1;
UPDATE audit_log      SET organization_id = 1;

ALTER TABLE users          MODIFY organization_id BIGINT NOT NULL, ADD CONSTRAINT fk_users_org FOREIGN KEY (organization_id) REFERENCES organizations (id);
ALTER TABLE hotel_settings MODIFY organization_id BIGINT NOT NULL, ADD CONSTRAINT fk_settings_org FOREIGN KEY (organization_id) REFERENCES organizations (id);
ALTER TABLE room_types     MODIFY organization_id BIGINT NOT NULL, ADD CONSTRAINT fk_room_types_org FOREIGN KEY (organization_id) REFERENCES organizations (id);
ALTER TABLE rooms          MODIFY organization_id BIGINT NOT NULL, ADD CONSTRAINT fk_rooms_org FOREIGN KEY (organization_id) REFERENCES organizations (id);
ALTER TABLE guests         MODIFY organization_id BIGINT NOT NULL, ADD CONSTRAINT fk_guests_org FOREIGN KEY (organization_id) REFERENCES organizations (id);
ALTER TABLE reservations   MODIFY organization_id BIGINT NOT NULL, ADD CONSTRAINT fk_res_org FOREIGN KEY (organization_id) REFERENCES organizations (id);
ALTER TABLE payments       MODIFY organization_id BIGINT NOT NULL, ADD CONSTRAINT fk_pay_org FOREIGN KEY (organization_id) REFERENCES organizations (id);
ALTER TABLE payment_links  MODIFY organization_id BIGINT NOT NULL, ADD CONSTRAINT fk_link_org FOREIGN KEY (organization_id) REFERENCES organizations (id);
ALTER TABLE charges        MODIFY organization_id BIGINT NOT NULL, ADD CONSTRAINT fk_charge_org FOREIGN KEY (organization_id) REFERENCES organizations (id);
ALTER TABLE audit_log      MODIFY organization_id BIGINT NOT NULL, ADD CONSTRAINT fk_audit_org FOREIGN KEY (organization_id) REFERENCES organizations (id);

-- Names that were unique for the one hotel are now unique inside a company.
ALTER TABLE users      DROP INDEX uq_users_username, ADD CONSTRAINT uq_users_username UNIQUE (organization_id, username);
ALTER TABLE room_types DROP INDEX uq_room_types_name, ADD CONSTRAINT uq_room_types_name UNIQUE (organization_id, name_en);
ALTER TABLE rooms      DROP INDEX uq_rooms_number, ADD CONSTRAINT uq_rooms_number UNIQUE (organization_id, room_number);
ALTER TABLE reservations DROP INDEX uq_reservations_number, ADD CONSTRAINT uq_reservations_number UNIQUE (organization_id, reservation_number);

ALTER TABLE payments DROP INDEX uq_pay_request, ADD CONSTRAINT uq_pay_request UNIQUE (organization_id, request_key);
ALTER TABLE charges  DROP INDEX uq_charge_request, ADD CONSTRAINT uq_charge_request UNIQUE (organization_id, request_key);

-- Settings were one row (id = 1); now one row per company.
ALTER TABLE hotel_settings DROP CHECK ck_settings_single;
ALTER TABLE hotel_settings DROP PRIMARY KEY, DROP COLUMN id, ADD PRIMARY KEY (organization_id);

CREATE INDEX idx_guests_org ON guests (organization_id, full_name);
CREATE INDEX idx_res_org ON reservations (organization_id, check_in);
CREATE INDEX idx_pay_org ON payments (organization_id);
CREATE INDEX idx_charge_org ON charges (organization_id);
CREATE INDEX idx_audit_org ON audit_log (organization_id, created_at);

-- New role SUPER_ADMIN: runs the platform (companies, plans). It lives only in the owner company.
ALTER TABLE users DROP CHECK ck_users_role;
ALTER TABLE users ADD CONSTRAINT ck_users_role
    CHECK (role IN ('SUPER_ADMIN', 'ADMIN', 'RECEPTIONIST', 'EMPLOYEE', 'VIEWER', 'GUEST'));
-- An upgraded Guest database gets one: its oldest manager.
UPDATE users SET role = 'SUPER_ADMIN'
WHERE id = (SELECT id FROM (SELECT MIN(id) AS id FROM users WHERE role = 'ADMIN' AND organization_id = 1) first_admin);
