-- Photos for room types (up to 4, first = cover), service catalog items and the hotel itself.
-- The file lives on disk under <royal.media.dir>/<organization_id>/<file_name>; this row is what makes it visible.
CREATE TABLE media_files (
    id              BIGINT       NOT NULL AUTO_INCREMENT PRIMARY KEY,
    organization_id BIGINT       NOT NULL,
    owner_type      VARCHAR(20)  NOT NULL,
    owner_id        BIGINT       NOT NULL,
    file_name       VARCHAR(60)  NOT NULL,
    content_type    VARCHAR(30)  NOT NULL,
    size_bytes      INT          NOT NULL,
    sort_order      INT          NOT NULL DEFAULT 0,
    created_at      TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    CONSTRAINT fk_media_org FOREIGN KEY (organization_id) REFERENCES organizations (id),
    CONSTRAINT uq_media_file UNIQUE (file_name),
    CONSTRAINT ck_media_owner CHECK (owner_type IN ('ROOM_TYPE', 'CATALOG_ITEM', 'HOTEL')),
    KEY idx_media_owner (organization_id, owner_type, owner_id, sort_order)
);

-- A short text about each room type, shown to guests next to the photos.
ALTER TABLE room_types
    ADD COLUMN description_en VARCHAR(500) NULL,
    ADD COLUMN description_ar VARCHAR(500) NULL;

-- What a hotel sells besides rooms: restaurant menu, laundry, spa, minibar, transport.
CREATE TABLE catalog_items (
    id              BIGINT       NOT NULL AUTO_INCREMENT PRIMARY KEY,
    organization_id BIGINT       NOT NULL,
    category        VARCHAR(20)  NOT NULL,
    name_en         VARCHAR(120) NOT NULL,
    name_ar         VARCHAR(120) NULL,
    description_en  VARCHAR(500) NULL,
    description_ar  VARCHAR(500) NULL,
    price_minor     BIGINT       NOT NULL,
    active          BOOLEAN      NOT NULL DEFAULT TRUE,
    version         INT          NOT NULL DEFAULT 0,
    created_at      TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    CONSTRAINT fk_catalog_org FOREIGN KEY (organization_id) REFERENCES organizations (id),
    CONSTRAINT uq_catalog_name UNIQUE (organization_id, category, name_en),
    CONSTRAINT ck_catalog_category CHECK (category IN
        ('ROOM_SERVICE', 'RESTAURANT', 'MINIBAR', 'LAUNDRY', 'SPA', 'TRANSPORT', 'OTHER')),
    CONSTRAINT ck_catalog_price CHECK (price_minor > 0),
    KEY idx_catalog_org (organization_id, category)
);
