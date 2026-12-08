-- A breadcrumb for pending charges: when a pending transaction posts, the posted row keeps the pending amount it
-- replaced (the pending row itself is deleted). Null for a transaction that was never pending, or posted before this.
-- Lets us see whether a bank reports pending amounts differently (e.g. with the sign reversed) from what posts.
ALTER TABLE transactions ADD COLUMN pending_amount_cents bigint;
