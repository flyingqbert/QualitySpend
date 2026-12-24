-- First-run walkthrough "Getting started" (design/onboarding/plan.md §7): everyone who exists when this runs already
-- uses the app, so they're marked as having seen it (phone: welcome, web: welcome_web). People who sign up later have
-- no row, so it opens for them. users has no soft delete (Delete account removes the row), so every row is a live person.
INSERT INTO person_guides (person_id, guide)
SELECT u.id, g.guide FROM users u CROSS JOIN (VALUES ('welcome'), ('welcome_web')) AS g(guide)
ON CONFLICT DO NOTHING;
