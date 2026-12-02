-- Bills: the person's monthly bill sheet. One card per bill type ("Electric", "Phone", "Target Card"), in a fixed
-- order, in two sections (bills, withholding). A month's amount is an entry (imported from the sheet, or typed in)
-- or, without one, the sum of that month's transactions carrying the type's label.
CREATE TABLE bill_types (
    id        uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id   uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    name      text NOT NULL CHECK (char_length(name) BETWEEN 1 AND 60),
    kind      text NOT NULL CHECK (kind IN ('bill', 'withholding')),
    position  int  NOT NULL,
    -- Transactions with this label count toward the card (months without an entry).
    label_id  uuid REFERENCES labels(id) ON DELETE SET NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (user_id, name)
);

CREATE TABLE bill_entries (
    type_id      uuid   NOT NULL REFERENCES bill_types(id) ON DELETE CASCADE,
    month        date   NOT NULL CHECK (extract(day FROM month) = 1),
    amount_cents bigint NOT NULL,
    -- Who was paid that month when it changes under one type (Verizon, then AT&T under Phone).
    payee        text CHECK (payee IS NULL OR char_length(payee) <= 100),
    paid         boolean NOT NULL DEFAULT false,
    PRIMARY KEY (type_id, month)
);

-- The account balance the month's bills and withholding come out of ("Account Balance(Prev)" on the sheet).
CREATE TABLE bill_months (
    user_id              uuid   NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    month                date   NOT NULL CHECK (extract(day FROM month) = 1),
    balance_before_cents bigint NOT NULL,
    PRIMARY KEY (user_id, month)
);
