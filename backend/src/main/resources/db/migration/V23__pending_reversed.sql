-- "Pending charges come in reversed": some cards (BCU's Visa) report pending charges with the opposite sign of
-- their posted version. On: sync flips a pending amount on the way in, so it counts as spending right away; the
-- posted version (correct sign) replaces it as usual. Flipping the switch flips the account's pending rows too.
ALTER TABLE accounts ADD COLUMN pending_reversed boolean NOT NULL DEFAULT false;
