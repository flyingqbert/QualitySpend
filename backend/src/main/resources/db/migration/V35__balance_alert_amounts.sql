-- Balance alerts, custom amounts (design/balance-alerts/custom-amounts.md §2.2, §5.1): the near-limit alert moves from a
-- percent of the limit to dollars left before it. Add, don't drop (deploy/README): credit_alert_percent and its CHECK
-- stay until V36, but nothing reads or writes them any more. Low balance is unchanged (low_balance_cents takes any cents).

ALTER TABLE accounts
    -- The amount left that alerts (shared BalanceAlertLevels.amountAllowed; a backend test checks the CHECK against it).
    -- Null = off, or not set yet (a card waiting for a limit).
    ADD COLUMN credit_alert_left_cents bigint CHECK (credit_alert_left_cents BETWEEN 1 AND 100000000),
    -- A person turned the near-limit alert off: sticky (only the owner's switch, or a PATCH with an amount, clears it).
    -- HELOCs start true. Null amount + false = never set: BalanceAlertEpisodes.reconcile fills the default once a limit arrives.
    ADD COLUMN credit_alert_off boolean NOT NULL DEFAULT false,
    -- Written only by BalanceAlertEpisodes.recompute; null = this card's first look since V35, which starts episodes
    -- silently (a V34 instance still serving during the rollout never writes it).
    ADD COLUMN credit_alert_checked_at timestamptz;

-- Each card's percent → dollars left on its effective limit, rounded half up to $10, at least $10 and less than the
-- limit (limits of $10 or less: cents, at least 1¢). A backend test re-runs this statement and checks it against the
-- same rounding in Kotlin. No limit: stays never set; reconcile fills it when a limit arrives.
UPDATE accounts SET credit_alert_left_cents = LEAST(100000000, CASE
        WHEN GREATEST(ROUND(COALESCE(credit_limit_manual, credit_limit) * (100 - credit_alert_percent) / 100000.0) * 1000, 1000)
             < COALESCE(credit_limit_manual, credit_limit)
            THEN GREATEST(ROUND(COALESCE(credit_limit_manual, credit_limit) * (100 - credit_alert_percent) / 100000.0) * 1000, 1000)
        ELSE GREATEST(ROUND(COALESCE(credit_limit_manual, credit_limit) * (100 - credit_alert_percent) / 100.0), 1)
    END)
  WHERE credit_alert_percent IS NOT NULL AND credit_alert_left_cents IS NULL AND COALESCE(credit_limit_manual, credit_limit) > 1;

-- Off under V34 (a card or credit line with no percent) stays off; so do HELOCs never turned on.
UPDATE accounts SET credit_alert_off = true
  WHERE credit_alert_percent IS NULL AND credit_alert_left_cents IS NULL AND type IN ('credit', 'loan');
