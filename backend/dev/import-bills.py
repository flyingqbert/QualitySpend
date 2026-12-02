#!/usr/bin/env python3
"""
LOCAL ONLY: imports a monthly bill sheet into Budgets › Bills for one user. Safe to re-run (upserts).

Input, one month per line:   YYYY-MM|<balance before, cents or empty>|item^item^...
An item:                     <type>~<b|w>~<payee or empty>~<amount cents>~<1 if paid else 0>
("b" = bills, "w" = withholding; type "Other" is skipped.)

    python3 backend/dev/import-bills.py <data file> <firebase uid> [--db qualityspend_prod]
        [--label-months 12] [--link "Mortgage holdout=Mortgage"] [--skip-label "Account Min Balance"]

Types keep the order of the latest month, then older ones in the order they first appear. Every type with an
amount in the last --label-months months gets a label "Bill: <type>" (created if missing) tied to its card, unless
--link names an existing label for it or --skip-label leaves it without (plans like a minimum balance, which no
transaction pays). The data file holds personal finances: keep it out of git.
"""
import argparse
import subprocess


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
        sql.append(
            f"INSERT INTO bill_types (user_id, name, kind, position) SELECT id, {q(t)}, {q(kinds[t])}, {pos} FROM u "
            f"ON CONFLICT (user_id, name) DO UPDATE SET kind = EXCLUDED.kind, position = EXCLUDED.position;")
        if label:
            if t not in links:
                sql.append(f"INSERT INTO labels (user_id, name) SELECT id, {q(label)} FROM u "
                           f"WHERE NOT EXISTS (SELECT 1 FROM labels l WHERE l.user_id = u.id AND lower(l.name) = lower({q(label)}));")
            sql.append(f"UPDATE bill_types bt SET label_id = l.id FROM labels l, u WHERE bt.user_id = u.id AND bt.name = {q(t)} "
                       f"AND l.user_id = u.id AND lower(l.name) = lower({q(label)});")
    for ym, before, rows in months:
        m = f"DATE {q(ym + '-01')}"
        if before is not None:
            sql.append(f"INSERT INTO bill_months (user_id, month, balance_before_cents) SELECT id, {m}, {before} FROM u "
                       f"ON CONFLICT (user_id, month) DO UPDATE SET balance_before_cents = EXCLUDED.balance_before_cents;")
        for t, _, payee, cents, paid in rows:
            sql.append(f"INSERT INTO bill_entries (type_id, month, amount_cents, payee, paid) "
                       f"SELECT bt.id, {m}, {cents}, {q(payee)}, {str(paid).lower()} FROM bill_types bt, u WHERE bt.user_id = u.id AND bt.name = {q(t)} "
                       f"ON CONFLICT (type_id, month) DO UPDATE SET amount_cents = EXCLUDED.amount_cents, payee = EXCLUDED.payee, paid = EXCLUDED.paid;")
    sql.append("COMMIT;")
    subprocess.run(["psql", "-q", "-U", "qualityspend", "-d", a.db], input="\n".join(sql), text=True, check=True)
    entries = sum(len(r) for _, _, r in months)
    print(f"Imported {len(months)} months, {len(order)} bill types, {entries} entries into {a.db}.")


if __name__ == "__main__":
    main()
