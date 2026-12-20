#!/usr/bin/env python3
"""
LOCAL ONLY: imports a monthly bill sheet into Budgets › Bills for one user. Safe to re-run (upserts). Needs V31.

Input, one month per line:   YYYY-MM|<balance before, cents or empty>|item^item^...
An item:                     <type>~<b|w>~<payee or empty>~<amount cents>~<1 if paid else 0>
("b" = bills, "w" = withholding; type "Other" is skipped.)

    python3 backend/dev/import-bills.py <data file> <firebase uid> [--db qualityspend_prod]
        [--label-months 12] [--link "Mortgage holdout=Mortgage"] [--skip-label "Account Min Balance"]

Types keep the order of the latest month, then older ones in the order they first appear. Names match cards the way
the server compares them (bill_name_key: case and spaces don't matter). A type without a card gets one. A card removed
in the app stays removed: the months before it ended go to it, later ones to the card that isn't removed, or, without
one, they're skipped (and listed). A card's kind never changes: a type that's a bill in one and withholding in the
other is skipped (and listed).

Every type with an amount in the last --label-months months gets a label "Bill: <type>" (created if missing) tied to
its card, unless --link names an existing label for it or --skip-label leaves it without (plans like a minimum balance,
which no transaction pays). Only a card without a label gets one, and only a label no other card holds, so a re-run
never undoes a label picked in the app. The data file holds personal finances: keep it out of git.
"""
import argparse
import subprocess

# One block per type. The name picks the cards (design/bills-setup/plan.md §8); everything after is by id.
TYPE_BLOCK = """DO $import$
DECLARE
    uid uuid := (SELECT id FROM u);
    type_name text := {name};
    label_name text := {label};
    live uuid;
    target uuid;
    label uuid;
    r record;
BEGIN
    SELECT id INTO live FROM bill_types
    WHERE user_id = uid AND end_month IS NULL AND bill_name_key(name) = bill_name_key(type_name)
    ORDER BY (name = type_name) DESC, position, id LIMIT 1;
    IF EXISTS (SELECT 1 FROM bill_types WHERE id = live AND kind <> {kind}) THEN
        RAISE NOTICE 'Skipped %: the card with this name is %, the sheet says %', type_name, (SELECT kind FROM bill_types WHERE id = live), {kind};
        RETURN;
    END IF;
    IF live IS NOT NULL THEN
        UPDATE bill_types SET position = {pos} WHERE id = live;
    ELSIF NOT EXISTS (SELECT 1 FROM bill_types WHERE user_id = uid AND bill_name_key(name) = bill_name_key(type_name)) THEN
        INSERT INTO bill_types (user_id, name, kind, position) VALUES (uid, type_name, {kind}, {pos}) RETURNING id INTO live;
    END IF;

    IF label_name IS NOT NULL AND EXISTS (SELECT 1 FROM bill_types WHERE id = live AND label_id IS NULL) THEN
        SELECT id INTO label FROM labels WHERE user_id = uid AND lower(name) = lower(label_name);
        IF label IS NULL AND {create_label} THEN
            INSERT INTO labels (user_id, name) VALUES (uid, label_name) RETURNING id INTO label;
        END IF;
        IF label IS NOT NULL AND NOT EXISTS (SELECT 1 FROM bill_types WHERE user_id = uid AND label_id = label) THEN
            UPDATE bill_types SET label_id = label, label_from = NULL WHERE id = live;
        END IF;
    END IF;

    FOR r IN SELECT * FROM (VALUES {entries}) AS e(month, cents, payee, paid) LOOP
        -- The removed card that ended soonest after the month, else the one that isn't removed.
        SELECT id INTO target FROM bill_types
        WHERE user_id = uid AND end_month > r.month AND bill_name_key(name) = bill_name_key(type_name)
        ORDER BY end_month, position, id LIMIT 1;
        target := coalesce(target, live);
        IF target IS NULL THEN
            RAISE NOTICE 'Skipped % %: the card was removed before it', to_char(r.month, 'YYYY-MM'), type_name;
        ELSE
            INSERT INTO bill_entries (type_id, month, amount_cents, payee, paid) VALUES (target, r.month, r.cents, r.payee, r.paid)
            ON CONFLICT (type_id, month) DO UPDATE SET amount_cents = EXCLUDED.amount_cents, payee = EXCLUDED.payee, paid = EXCLUDED.paid;
        END IF;
    END LOOP;
END $import$;"""


def q(s):
    return "NULL" if s is None else "'" + str(s).replace("'", "''") + "'"


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("data")
    ap.add_argument("uid")
    ap.add_argument("--db", default="qualityspend_prod")
    ap.add_argument("--label-months", type=int, default=12)
    ap.add_argument("--link", action="append", default=[], help='"<type>=<existing label name>"')
    ap.add_argument("--skip-label", action="append", default=[], help="a type that gets no label")
    a = ap.parse_args()

    months = []
    for line in open(a.data):
        line = line.strip()
        if not line:
            continue
        ym, before, items = line.split("|")
        rows = []
        for it in items.split("^"):
            t, k, payee, cents, paid = it.split("~")
            if t == "Other":
                continue
            rows.append((t, "bill" if k == "b" else "withholding", payee or None, int(cents), paid == "1"))
        months.append((ym, int(before) if before else None, rows))
    months.sort()

    order, kinds = [], {}
    for _, _, rows in reversed(months[-1:]):
        for t, k, *_ in rows:
            if t not in order:
                order.append(t)
    for _, _, rows in months:
        for t, k, *_ in rows:
            kinds.setdefault(t, k)
            if t not in order:
                order.append(t)
    recent = {t for _, _, rows in months[-a.label_months:] for t, *_ in rows}
    links = dict(x.split("=", 1) for x in a.link)

    sql = ["\\set ON_ERROR_STOP on", "BEGIN;",
           f"CREATE TEMP TABLE u AS SELECT id FROM users WHERE firebase_uid = {q(a.uid)};",
           "DO $$ BEGIN IF (SELECT count(*) FROM u) <> 1 THEN RAISE EXCEPTION 'unknown user'; END IF; END $$;"]
    for pos, t in enumerate(order):
        # Only bills fill in from labels; withholding is set by hand in the app (and can't have one).
        label = None if kinds[t] == "withholding" else links.get(t) or (f"Bill: {t}" if t in recent and t not in a.skip_label else None)
        entries = ", ".join(
            f"(DATE {q(ym + '-01')}, {cents}::bigint, {q(payee)}::text, {str(paid).lower()})"
            for ym, _, rows in months for name, _, payee, cents, paid in rows if name == t)
        if "$import$" in t + (label or "") + entries:
            raise SystemExit("The data can't contain $import$")
        sql.append(TYPE_BLOCK.format(name=q(t), label=q(label), kind=q(kinds[t]), pos=pos, entries=entries,
                                     create_label=str(t not in links).lower()))
    for ym, before, _ in months:
        m = f"DATE {q(ym + '-01')}"
        if before is not None:
            sql.append(f"INSERT INTO bill_months (user_id, month, balance_before_cents) SELECT id, {m}, {before} FROM u "
                       f"ON CONFLICT (user_id, month) DO UPDATE SET balance_before_cents = EXCLUDED.balance_before_cents;")
    sql.append("COMMIT;")
    subprocess.run(["psql", "-q", "-U", "qualityspend", "-d", a.db], input="\n".join(sql), text=True, check=True)
    entries = sum(len(r) for _, _, r in months)
    print(f"Imported {len(months)} months, {len(order)} bill types, {entries} entries into {a.db} (any skipped are listed above).")


if __name__ == "__main__":
    main()
