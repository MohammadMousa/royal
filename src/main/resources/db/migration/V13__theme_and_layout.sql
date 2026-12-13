-- Look of a hotel's dashboard: a theme (whitelisted in SettingsController) and where the navigation sits.
ALTER TABLE hotel_settings
    ADD COLUMN theme_key  VARCHAR(30) NULL,
    ADD COLUMN nav_layout VARCHAR(10) NULL;
ALTER TABLE hotel_settings ADD CONSTRAINT ck_settings_nav CHECK (nav_layout IS NULL OR nav_layout IN ('sidebar', 'top', 'rail'));
