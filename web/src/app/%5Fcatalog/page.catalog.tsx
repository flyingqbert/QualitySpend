"use client";

// The design-system catalog at /_catalog/. Only built with QS_CATALOG=1 (`pnpm build:catalog`): `.catalog.tsx` is a
// page extension in that mode alone, so production exports never contain it. Playwright snapshots + axe run on it.

import { useEffect, useState } from "react";
import {
  Button,
  Card,
  CategoryChip,
  ConfirmDialog,
  EmptyState,
  ErrorState,
  Icon,
  IconButton,
  InlineErrorBanner,
  Kbd,
  LabelChip,
  LabeledSwitch,
  ListCard,
  MoneyField,
  NavigationRow,
  NeedsReviewChip,
  OptionGroup,
  OptionRow,
  PaidFromChip,
  PeekButton,
  PendingChip,
  RollsOverChip,
  RoleChip,
  SegmentedControl,
  Sheet,
  SkeletonList,
  SplitChip,
  SuggestedChip,
  TextField,
  Toast,
  ToastProvider,
  useToast,
} from "@/ui";
import { QrCode } from "@/ui/components/QrCode";
import { ICON_PATHS, type IconName } from "@/ui/icons/paths";
import styles from "./catalog.module.css";

const THEMES = ["System", "Light", "Dark"] as const;
const CATEGORIES = ["Dining out", "Groceries", "Gas & transit", "Household"] as const;

export default function CatalogPage() {
  return (
    <ToastProvider>
      <Catalog />
    </ToastProvider>
  );
}

function Catalog() {
  const [theme, setTheme] = useState(0);
  const [category, setCategory] = useState<string>("Dining out");
  const [rollover, setRollover] = useState(true);
  const [leaveOut, setLeaveOut] = useState(false);
  const [hideBalances, setHideBalances] = useState(true);
  const [note, setNote] = useState("");
  const [amount, setAmount] = useState("23.85");
  const [budget, setBudget] = useState("12.3.4");
  const [view, setView] = useState(0);
  const [sheet, setSheet] = useState<"dialog" | "panel" | null>(null);
  const [confirm, setConfirm] = useState(false);
  const toast = useToast();
  const [hydrated, setHydrated] = useState(false);
  useEffect(() => setHydrated(true), []);

  return (
    <main className={styles.page} data-hydrated={hydrated || undefined}>
      <header className={styles.header}>
        <div>
          <h1 className={styles.h1}>Design system</h1>
          <p className={styles.lead}>Web twins of Android&apos;s ui/designsystem. Development builds only.</p>
        </div>
        <SegmentedControl
          label="Theme"
          options={THEMES}
          selectedIndex={theme}
          className={styles.theme}
          onSelect={(i) => {
            setTheme(i);
            const root = document.documentElement;
            if (i === 0) delete root.dataset.theme;
            else root.dataset.theme = i === 1 ? "light" : "dark";
          }}
        />
      </header>

      <div className={styles.grid}>
        <Card as="section" title="Type">
          <div className={styles.stack}>
            <p className={styles.pageTitle}>Page title 28</p>
            <p className={styles.heroAmount}>$2,219.36</p>
            <p className={styles.screenTitle}>Screen title 26</p>
            <p className={styles.monthTitle}>November 2026</p>
            <p className={styles.cardTitle}>Card title 17</p>
            <p className={styles.body}>Body 15. Chipotle, Dining out, Needs review.</p>
            <p className={styles.label}>Label 14/500</p>
            <p className={styles.caption}>Caption 13, muted</p>
            <p className={styles.amount}>$1,234.56 tabular</p>
          </div>
        </Card>

        <Card as="section" title="Buttons">
          <div className={styles.wrap}>
            <Button variant="primary" icon="Check" shortcut={<Kbd>↵</Kbd>}>
              Mark reviewed
            </Button>
            <Button>Sync now</Button>
            <Button emphasis icon="Plus">
              Link another account
            </Button>
            <Button variant="text">Add split line</Button>
            <Button variant="text" muted>
              Remove split
            </Button>
          </div>
          <div className={styles.wrap}>
            <Button variant="primary" loading loadingText="Syncing…">
              Sync now
            </Button>
            <Button loading loadingText="Opening Plaid…">
              Link a bank
            </Button>
            <Button variant="primary" disabled>
              Save
            </Button>
            <Button variant="destructive">Delete my account</Button>
            <Button variant="ink">Continue with Apple</Button>
          </div>
          <div className={styles.wrap}>
            <Button size="small" icon="Sync">
              Small
            </Button>
            <Button variant="primary" size="large" fullWidth>
              Large, full width
            </Button>
          </div>
        </Card>

        <Card as="section" title="Icon buttons and icons">
          <div className={styles.wrap}>
            <IconButton icon="ChevronLeft" label="Previous month" outlined />
            <IconButton icon="ChevronRight" label="Next month" outlined />
            <IconButton icon="Close" label="Close" tone="muted" />
            <IconButton icon="Edit" label="Edit budget" tone="accent" />
            <IconButton icon="Trash" label="Delete rule" disabled />
            {/* Hide balances: masked (Eye, Show) and peeking (EyeOff, Hide). */}
            <PeekButton peeking={false} onClick={() => {}} showLabel="Show balance for BCU Visa Signature ••4417" />
            <PeekButton peeking onClick={() => {}} />
          </div>
          <ul className={styles.icons} aria-label="Icons">
            {(Object.keys(ICON_PATHS) as IconName[]).map((name) => (
              <li key={name} className={styles.iconCell}>
                <Icon name={name} size={22} />
                <span>{name}</span>
              </li>
            ))}
          </ul>
        </Card>

        <Card as="section" title="Status chips">
          <div className={styles.wrap}>
            <CategoryChip name="Dining out" />
            <CategoryChip name="Uncategorized" uncategorized />
            <NeedsReviewChip />
            <NeedsReviewChip large />
            <PendingChip />
            <SuggestedChip />
            <SplitChip parts={2} />
            <LabelChip name="Kids" />
            <PaidFromChip text="Paid from Couch" />
            <RollsOverChip />
            <RoleChip text="Owner" />
          </div>
        </Card>

        <Card as="section" title="QR code">
          <QrCode payload="https://qualityspend.web.app/join?code=K7MP2QXR" label="QR code with the invite link" />
        </Card>

        <section className={styles.section} aria-labelledby="rows-h">
          <h2 id="rows-h" className={styles.h2}>
            Navigation rows
          </h2>
          <ListCard>
            <NavigationRow icon="Rules" title="Rules" trailing="3" onClick={() => toast.show({ message: "Rules" })} />
            <NavigationRow icon="Categories" title="Manage categories" subtitle="12 categories, 2 archived" href="#rows-h" />
            <NavigationRow icon="Devices" title="Signed-in devices" trailing="2" trailingIcon="ChevronDown" onClick={() => {}} />
            <NavigationRow title="Web" subtitle="4 browsers · active now" expanded={false} onClick={() => {}} />
            {/* An amount (Upcoming's rows): ink and tabular before the chevron; under the subtitle at large text. */}
            <NavigationRow title="Xcel Energy" subtitle="Dec 16–19 · Monthly" amount="about $84" onClick={() => {}} />
            <NavigationRow icon="Plus" title="New category" accent showChevron={false} onClick={() => {}} />
            <NavigationRow icon="Trash" title="Delete account" destructive showChevron={false} onClick={() => setConfirm(true)} />
          </ListCard>
          {/* Group headings inside a card (heading={3}): never the card's title; no line between a header and its rows. */}
          <ListCard>
            <div>
              <NavigationRow title="Cards and loans" trailing="2 accounts" expanded heading={3} controls="catalog-group-cards" onClick={() => {}} />
              <div id="catalog-group-cards" className={styles.groupRows}>
                <NavigationRow title="Auto loan ••2210" trailing="$8,940.00" onClick={() => {}} />
                <NavigationRow title="BCU Visa Signature ••4417" trailing="$412.38" onClick={() => {}} />
              </div>
            </div>
            <NavigationRow title="Checking and savings" trailing="2 accounts" expanded={false} heading={3} onClick={() => {}} />
          </ListCard>
        </section>

        <section className={styles.section} aria-labelledby="options-h">
          <h2 id="options-h" className={styles.h2}>
            Option rows
          </h2>
          <OptionGroup label="Category">
            {CATEGORIES.map((c, i) => (
              <OptionRow key={c} title={c} selected={category === c} suggested={c === "Dining out"} shortcut={String(i + 1)} onSelect={() => setCategory(c)} />
            ))}
            <OptionRow title="New category" icon="Plus" selected={false} onSelect={() => {}} />
          </OptionGroup>
        </section>

        <ListCard>
          <LabeledSwitch
            icon="EyeOff"
            label="Hide balances"
            description="Bank balances and retirement amounts stay hidden on this device until you tap the eye."
            checked={hideBalances}
            onCheckedChange={setHideBalances}
            className={styles.listSwitch}
          />
          <NavigationRow icon="Rules" title="Rules" trailing="3" onClick={() => {}} />
        </ListCard>

        <Card as="section" title="Switches">
          <LabeledSwitch label="Rollover" description="Unspent money carries into next month" checked={rollover} onCheckedChange={setRollover} />
          <LabeledSwitch label="Leave out of budgets" description="For transfers and payments that aren't spending" checked={leaveOut} onCheckedChange={setLeaveOut} />
          <LabeledSwitch label="Count in Overview" checked={false} onCheckedChange={() => {}} disabled />
        </Card>

        <Card as="section" title="Fields">
          <div className={styles.stack}>
            <TextField label="Note" placeholder="Add a note" value={note} onValueChange={setNote} description="Only you and your family see notes." />
            <MoneyField label="Amount" value={amount} onValueChange={setAmount} />
            <MoneyField label="Monthly budget" value={budget} onValueChange={setBudget} error="Enter an amount like 250 or 250.00" />
          </div>
        </Card>

        <Card as="section" title="Segmented control">
          <SegmentedControl label="Budgets view" options={["Spending", "Saving"]} selectedIndex={view} onSelect={setView} />
        </Card>

        <Card as="section" title="Sheets and dialogs">
          <div className={styles.wrap}>
            <Button onClick={() => setSheet("dialog")}>Open sheet</Button>
            <Button onClick={() => setSheet("panel")}>Open side panel</Button>
            <Button onClick={() => setConfirm(true)}>Open confirm</Button>
          </div>
          <div className={styles.stack}>
            <Sheet inline open title="Category" subtitle="Chipotle · $23.85" onOpenChange={() => {}} footer={<Button variant="primary" fullWidth>Save split</Button>}>
              <p className={styles.caption}>Sheet body. Below 640px this is a bottom sheet; above, a dialog or side panel.</p>
            </Sheet>
            <ConfirmDialog
              inline
              open
              onOpenChange={() => {}}
              title="Delete your account?"
              body="This deletes your purchases, budgets and rules on every device. It can't be undone."
              confirmLabel="Delete my account"
              onConfirm={() => {}}
              destructive
            />
          </div>
        </Card>

        <Card as="section" title="Toast">
          <Toast message="Filed Chipotle as Dining out." actionLabel="Undo" onAction={() => {}} onDismiss={() => {}} />
          <div className={styles.wrap}>
            <Button onClick={() => toast.show({ message: "Filed 3 as Groceries.", actionLabel: "Undo", onAction: () => {} })}>Show toast</Button>
          </div>
        </Card>

        <section className={styles.section} aria-labelledby="states-h">
          <h2 id="states-h" className={styles.h2}>
            States
          </h2>
          <InlineErrorBanner message="You're offline. Showing what was last synced." onRetry={() => {}} />
          <ErrorState headingLevel="h3" message="Couldn't reach QualitySpend. Try again." onRetry={() => {}} />
          <EmptyState headingLevel="h3" title="No transactions match" body="Try a different search or clear the filters." actionLabel="Clear filters" onAction={() => {}} />
          <SkeletonList rows={3} />
        </section>

        <Card as="section" title="Keyboard hints">
          <p className={styles.body}>
            Next <Kbd>J</Kbd> Previous <Kbd>K</Kbd> Jump to <Kbd>⌘K</Kbd> Shortcuts <Kbd>?</Kbd>
          </p>
        </Card>
      </div>

      <Sheet
        open={sheet !== null}
        onOpenChange={(o) => !o && setSheet(null)}
        variant={sheet ?? "dialog"}
        title="Category"
        subtitle="Chipotle · $23.85"
      >
        <OptionGroup label="Category">
          {CATEGORIES.map((c) => (
            <OptionRow key={c} title={c} selected={category === c} onSelect={() => { setCategory(c); setSheet(null); }} />
          ))}
        </OptionGroup>
      </Sheet>
      <ConfirmDialog
        open={confirm}
        onOpenChange={setConfirm}
        title="Delete your account?"
        body="This deletes your purchases, budgets and rules on every device. It can't be undone."
        confirmLabel="Delete my account"
        onConfirm={() => setConfirm(false)}
        destructive
      />
    </main>
  );
}
