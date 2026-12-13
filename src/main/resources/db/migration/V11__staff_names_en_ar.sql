-- A staff member's name in both languages. full_name stays as the fallback for older clients.
ALTER TABLE users
    ADD COLUMN full_name_en VARCHAR(150) NULL AFTER full_name,
    ADD COLUMN full_name_ar VARCHAR(150) NULL AFTER full_name_en;

-- Names already in the table go to the language they are written in.
UPDATE users SET full_name_ar = full_name WHERE full_name REGEXP '[؀-ۿ]';
UPDATE users SET full_name_en = full_name WHERE NOT (full_name REGEXP '[؀-ۿ]');
