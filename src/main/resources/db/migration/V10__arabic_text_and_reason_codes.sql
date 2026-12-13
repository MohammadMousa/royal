-- Text that reaches a guest's or a manager's screen must exist in Arabic as well.
-- A bill addition keeps the hotel's English wording and may carry an Arabic one (the catalog item's Arabic name).
ALTER TABLE charges ADD COLUMN description_ar VARCHAR(200) NULL;
UPDATE charges c SET c.description_ar = (SELECT i.name_ar FROM catalog_items i
    WHERE i.organization_id = c.organization_id AND i.category = c.category AND i.name_en = c.description);

-- A cancellation says why with a code the screens translate; the typed reason stays as a free-text note.
ALTER TABLE reservations ADD COLUMN cancel_reason_code VARCHAR(30) NULL;
UPDATE reservations SET cancel_reason_code = 'GUEST_ONLINE' WHERE cancel_reason = 'Cancelled online by the guest';
UPDATE reservations SET cancel_reason_code = CASE cancel_reason
    WHEN 'Change of travel plans' THEN 'PLANS_CHANGED'
    WHEN 'Found a closer hotel' THEN 'FOUND_ALTERNATIVE'
    WHEN 'Flight cancelled' THEN 'FLIGHT_CANCELLED'
    WHEN 'Booked by mistake' THEN 'BOOKED_BY_MISTAKE'
    WHEN 'Family emergency' THEN 'FAMILY_EMERGENCY'
    WHEN 'Meeting postponed' THEN 'MEETING_POSTPONED' END
WHERE cancel_reason_code IS NULL AND status = 'CANCELLED';
