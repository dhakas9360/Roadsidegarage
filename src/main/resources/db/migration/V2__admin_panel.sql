-- V2: platform admin panel.

-- Hibernate 6 used to add a CHECK constraint listing the allowed booking statuses and never updated it
-- (the old SchemaPatcher dropped it on every start). The BookingStatus enum in the code is the source of
-- truth, so make sure the constraint is gone everywhere. No-op where it doesn't exist.
ALTER TABLE bookings DROP CONSTRAINT IF EXISTS bookings_status_check;

-- when an account was created / last signed in (shown to admins; NULL for accounts older than this migration)
ALTER TABLE users ADD COLUMN created_at TIMESTAMP(6);
ALTER TABLE users ADD COLUMN last_login_at TIMESTAMP(6);

-- an admin can suspend a garage: hidden from search and closed to new bookings
ALTER TABLE garages ADD COLUMN suspended BOOLEAN DEFAULT FALSE NOT NULL;
