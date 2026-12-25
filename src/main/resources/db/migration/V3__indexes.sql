-- V3: indexes for the lookups the app does all the time. Until now only ids and unique columns had one
-- (PostgreSQL does not index foreign keys by itself), so every list read its whole table.

-- a customer's / technician's bookings, newest first
CREATE INDEX idx_bookings_user ON bookings (user_id, id);
CREATE INDEX idx_bookings_member ON bookings (assigned_member_id, id);
-- a garage's bookings: history (newest first), by status (queue, active jobs), and the daily limit check
CREATE INDEX idx_bookings_garage ON bookings (garage_id, id);
CREATE INDEX idx_bookings_garage_status ON bookings (garage_id, status);
CREATE INDEX idx_bookings_garage_date ON bookings (garage_id, appointment_date);
-- "does this vehicle already have an active booking?"
CREATE INDEX idx_bookings_vehicle ON bookings (vehicle_id);
-- admin: bookings with one status, newest first; bookings per day
CREATE INDEX idx_bookings_status ON bookings (status, id);
CREATE INDEX idx_bookings_created ON bookings (created_at);

-- notification list, and the unread badge every open app asks for
CREATE INDEX idx_notifications_user ON notifications (user_id, id);
CREATE INDEX idx_notifications_user_read ON notifications (user_id, read);

-- nearby search looks at a latitude/longitude box
CREATE INDEX idx_garages_location ON garages (latitude, longitude);
CREATE INDEX idx_garages_owner ON garages (owner_user_id);
CREATE INDEX idx_garage_members_garage ON garage_members (garage_id);
CREATE INDEX idx_vehicles_user ON vehicles (user_id);
CREATE INDEX idx_user_roles_role ON user_roles (role_id);
