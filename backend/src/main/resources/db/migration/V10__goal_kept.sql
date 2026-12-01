-- "Keep $150 in Couch": a reached goal paid for a purchase and kept what's left. It stays reached below its
-- target (holds the money, saves nothing more) until it's met again, its goal amount is raised, or it reopens.
ALTER TABLE savings_goals ADD COLUMN kept boolean NOT NULL DEFAULT false;
