-- V4: a technician who asks to join a garage gets no jobs (and no customer details) until its owner approves.
-- Everyone already on a team stays on it.
ALTER TABLE garage_members ADD COLUMN approved BOOLEAN DEFAULT TRUE NOT NULL;
