"use client";

import type { ReactNode } from "react";
import {
  WELCOME_EXAMPLE as EXAMPLE,
  WELCOME_TEXT,
  budgetLineDisplay,
  welcomePages,
  welcomeSkip,
  type WelcomeExampleRow,
  type WelcomePageKind,
} from "@/display";
import { SyncRow } from "@/features/accounts/BanksParts";
import { Arrow, BeforeAfter, ExampleCard } from "@/features/budgets/BillsGuide";
import { RuleRow } from "@/features/rules/RulesScreen";
import { BudgetProgressRow, Button, Card, ListCard, OptionGroup, OptionRow, TransactionRow, type TransactionRowModel } from "@/ui";
import { GuideSheet } from "@/ui/components/GuideSheet";
import styles from "./WelcomeGuide.module.css";

export interface WelcomeGuideProps {
  /** `FamilyCapabilities`: an owner links banks; a member's page 1 names the owner. */
  canManageBanks: boolean;
  canJoinFamily: boolean;
  ownerName: string | null;
  /** Left in any way: Skip, ×, Got it, Esc or a click outside. */
  onClose: () => void;
  /** Each page as it opens (the host writes "seen" when the last one opens). */
  onPage?: (page: number) => void;
}

/**
 * Getting started on the web (design/onboarding/plan.md §2.1, §6): four pages (`welcome_web`, no alerts page, as the
 * browser gets no push), "Skip" in the header on pages 1–3 (closes), × on the last, which ends with Back and Got it.
 * Pictures are the app's own components with made-up data, inert. Loaded on use (its own chunk), so the shell's first
 * load doesn't carry it.
 */
export function WelcomeGuide({ canManageBanks, canJoinFamily, ownerName, onClose, onPage }: WelcomeGuideProps) {
  const pages = welcomePages(canManageBanks, canJoinFamily, ownerName, "web").map((p) => ({ ...p, picture: PICTURES[p.kind] }));
  return (
    <GuideSheet
      title={WELCOME_TEXT.title}
      pages={pages}
      onClose={onClose}
      onPage={onPage}
      skip={(page) => welcomeSkip(page, null, "web")}
      closeLabel={WELCOME_TEXT.closeSpoken}
    />
  );
}

const row = (r: WelcomeExampleRow): TransactionRowModel => ({
  ...r,
  pending: false,
  splitCategories: null,
  splitCount: 0,
  labels: [],
  paidFrom: null,
  note: null,
  accessibleName: r.merchant,
});

const noop = () => undefined;

const PICTURES: Record<WelcomePageKind, (large: boolean) => ReactNode> = {
  Bank: () => (
    <div className={styles.stack}>
      <ListCard as="ul" className={styles.list}>
        <SyncRow title={EXAMPLE.bankName} reauth={false} detail={null} fixing={false} fixLabel="" />
      </ListCard>
      <ListCard as="ul" className={styles.list}>
        {EXAMPLE.justIn.map((t) => (
          <TransactionRow key={t.id} model={row(t)} />
        ))}
      </ListCard>
    </div>
  ),
  Review: () => (
    <div className={styles.stack}>
      <ListCard as="ul" className={styles.list}>
        <TransactionRow model={row(EXAMPLE.toReview)} />
      </ListCard>
      <Arrow down />
      <OptionGroup label={EXAMPLE.toReview.merchant} className={styles.options}>
        {EXAMPLE.categories.map((c) => (
          <OptionRow key={c} title={c} selected={c === EXAMPLE.picked} onSelect={noop} />
        ))}
      </OptionGroup>
      <Arrow down />
      <Button variant="primary" fullWidth tabIndex={-1}>
        {EXAMPLE.markReviewed}
      </Button>
    </div>
  ),
  // Stacked at every size: the rule row needs the width (its condition, switch and Edit).
  Rules: () => (
    <BeforeAfter
      large
      before={
        <ListCard as="ul" className={styles.list}>
          <RuleRow
            row={{ id: "example-rule", number: EXAMPLE.rule.number, condition: EXAMPLE.rule.condition, categoryName: EXAMPLE.rule.categoryName, labels: [], enabled: true, a11y: EXAMPLE.rule.condition }}
            onEdit={noop}
            onEnabled={noop}
          />
        </ListCard>
      }
      after={
        <ListCard as="ul" className={styles.list}>
          <TransactionRow model={row(EXAMPLE.filed)} />
        </ListCard>
      }
    />
  ),
  BudgetsAndBills: () => (
    <div className={styles.stack}>
      <Card padding="none">
        <ul className={styles.budgets}>
          {EXAMPLE.budgets.map((b) => (
            <li key={b.categoryId}>
              <BudgetProgressRow model={budgetLineDisplay(b)} />
            </li>
          ))}
        </ul>
      </Card>
      <div className={styles.bill}>
        <ExampleCard card={EXAMPLE.bill} />
      </div>
    </div>
  ),
  // Phones only (the web has no alerts page).
  Alerts: () => null,
};
