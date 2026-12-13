-- Per-hotel branding: an accent colour (#RRGGBB) and a square logo (stored like the cover photo, owner type HOTEL_LOGO).
ALTER TABLE hotel_settings ADD COLUMN accent_color CHAR(7) NULL;
ALTER TABLE hotel_settings ADD CONSTRAINT ck_settings_accent CHECK (accent_color IS NULL OR accent_color REGEXP '^#[0-9A-Fa-f]{6}$');
ALTER TABLE media_files DROP CHECK ck_media_owner;
ALTER TABLE media_files ADD CONSTRAINT ck_media_owner CHECK (owner_type IN ('ROOM_TYPE', 'CATALOG_ITEM', 'HOTEL', 'HOTEL_LOGO'));
