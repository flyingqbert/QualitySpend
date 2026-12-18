"use client";

import { useQueryClient } from "@tanstack/react-query";
import { useRouter } from "next/navigation";
import { useMemo, useRef, useState } from "react";
import {
  mergeOverrides,
  previewBodyFor,
  retirementKeys,
  useRetirementPlan,
  usePendingOverrides,
  useRetirementPreview,
  useRetirementWriter,
  withOverrides,
  type RetirementPlan,
  type SettingsChange,
} from "@/data/retirement";
import {
  balanceSpoken,
  currentMonth,
  income,
  lanes,
  percent,
  personCard,
  RETIREMENT,
  returnsChanged,
  tapFields,
  together,
  visitMessage,
  type RetirementTapFields,
} from "@/display/retirement";
import { amountVisibility } from "@/display/hiddenAmounts";
import { balanceCaption, cardDescription } from "@/display/retirementBalance";
import { useCapabilities } from "@/data/family";
import { PageHeader } from "@/shell/AppShell";
import { useAmountPeek, useHideBalances } from "@/shell/hideBalances";
import { Button, ButtonLink, EmptyState, ErrorState, Icon, InlineErrorBanner, SkeletonList, useMediaQuery, useToast } from "@/ui";
import { PersonCard, TogetherCard } from "./PersonCard";
import { RetirementChart } from "./RetirementChart";
import { RetirementDock } from "./RetirementDock";
import { balanceSheet, editorOf, RetirementSheets, tapSaves, type RetirementAccess, type RetirementSheet } from "./RetirementSheets";
import { RETIREMENT_WORDS as W } from "./strings";
import styles from "./Retirement.module.css";

export const ADD_PERSON_HREF = "/retirement/add/";

/** Retirement's peek groups (Android `RetirementPeek`): one Eye each. */
type RetirementPeekGroup = "chart" | "together" | "dock" | `person:${string}`;
const personGroup = (id: string): RetirementPeekGroup => `person:${id}`;

/** The browser's time zone (when a balance was updated is a date there). */
const timeZone = () => Intl.DateTimeFormat().resolvedOptions().timeZone;

/**
 * Retirement (`/retirement/`; Android `RetirementScreen`, wireframe 8): answer up front, controls docked. The chart
 * and its table, Together (for two), a card per person, the assumptions; the dock (both monthly incomes, the tax
 * link and the return sliders) is a sticky right column from 1024px and comes first on narrower screens. Every figure
 * is the server's: the saved plan's projection, or a preview of what's being dragged or saved.
 */
export function RetirementScreen() {
  const query = useRetirementPlan();
  const writer = useRetirementWriter();
  const pending = usePendingOverrides(writer);
  const qc = useQueryClient();
  const toast = useToast();
  const router = useRouter();
  const wide = useMediaQuery("(min-width: 1024px)");
  const zone = useMemo(timeZone, []);
  const [drag, setDrag] = useState<SettingsChange>({});
  const [sheet, setSheet] = useState<RetirementSheet | null>(null);
  /** A tap-save visit: the person as they were when the first tap-save editor opened (one Undo when settings close). */
  const visit = useRef<{ id: string; name: string; before: RetirementTapFields } | null>(null);
  // Hide balances: the chart (and its table), each person, Together and the dock peek one at a time.
  const [hideBalances] = useHideBalances();
  const peek = useAmountPeek<RetirementPeekGroup>(hideBalances);
  const peekOf = (group: RetirementPeekGroup) => (peek.masked ? { peeking: peek.peeking === group, onToggle: () => peek.toggle(group) } : undefined);
  // Linking accounts and Fix are the owner's (off until `/me` says who this is); members read them.
  const { capabilities, me } = useCapabilities();
  const access: RetirementAccess = { canEdit: capabilities.canManageBanks, ownerName: me?.familyOwnerName ?? W.ownerFallback };
  const now = new Date().toISOString();

  const plan = query.data;
  const overrides = mergeOverrides(pending, { settings: drag, people: {} });
  const body = plan ? previewBodyFor(plan, overrides) : null;
  const preview = useRetirementPreview(body, { immediate: Object.keys(drag).length === 0 });
  const shown = plan ? withOverrides(plan, overrides) : null;
  const projection = body ? (preview.data?.projection ?? plan?.projection ?? null) : (plan?.projection ?? null);
  const today = projection?.asOfMonth ?? currentMonth();

  const fail = (message: string) => toast.show({ message });

  const openSheet = (next: RetirementSheet) => {
    if (tapSaves(next) && "id" in next && (!visit.current || visit.current.id !== next.id)) {
      const p = shown?.people.find((x) => x.id === next.id);
      if (p) visit.current = { id: p.id, name: p.name, before: tapFields(p) };
    }
    setSheet(next);
  };

  /** Ends a tap-save visit: once its saves have landed, one Undo for whatever it changed (a failed save isn't offered). */
  const endVisit = async () => {
    const v = visit.current;
    visit.current = null;
    if (!v) return;
    await writer.whenIdle();
    const saved = qc.getQueryData<RetirementPlan>(retirementKeys.plan);
    const p = saved ? withOverrides(saved, writer.getPending()).people.find((x) => x.id === v.id) : null;
    if (!p) return;
    const now = tapFields(p);
    if (JSON.stringify(now) === JSON.stringify(v.before)) return;
    toast.show({
      message: visitMessage(p.name, v.before, now),
      actionLabel: "Undo",
      onAction: () => {
        const change: Partial<RetirementTapFields> = {};
        for (const k of Object.keys(v.before) as (keyof RetirementTapFields)[]) if (v.before[k] !== now[k]) (change as Record<string, unknown>)[k] = v.before[k];
        void writer.updatePerson(v.id, change).then((r) => {
          if (!r.ok) fail(r.error.message);
        });
      },
    });
  };

  /** Closing an editor goes back to the person's settings; closing anything else closes and ends the visit. */
  const closeSheet = () => {
    const id = editorOf(sheet);
    if (id) return setSheet({ kind: "settings", id });
    setSheet(null);
    void endVisit();
  };
  const closeAll = () => {
    setSheet(null);
    visit.current = null;
  };

  const release = (change: SettingsChange) => {
    setDrag({});
    void writer.updateSettings(change).then((r) => {
      if (!r.ok) fail(r.error.message);
    });
  };

  const addPerson = (people: number) =>
    people < RETIREMENT.MAX_PEOPLE ? (
      <ButtonLink href={ADD_PERSON_HREF} icon="Plus" fullWidth emphasis>
        {W.addPerson}
      </ButtonLink>
    ) : (
      // Disabled with the reason, not hidden; still focusable so the reason is read.
      <button type="button" className={styles.addDisabled} aria-disabled="true" aria-describedby="retirement-two-max">
        <Icon name="Person" size={20} />
        <span>
          <span className={styles.addDisabledTitle}>{W.addPerson}</span>
          <span id="retirement-two-max" className={styles.addDisabledReason}>
            {W.twoMax}
          </span>
        </span>
      </button>
    );

  const content = (() => {
    if (!plan || !shown) {
      return query.error ? <ErrorState message={query.error.readMessage} onRetry={() => void query.refetch()} retrying={query.isFetching} /> : <SkeletonList rows={4} label={W.loading} />;
    }
    const banner = query.error ? <InlineErrorBanner message={query.error.readMessage} onRetry={() => void query.refetch()} /> : null;
    if (shown.people.length === 0 || !projection) {
      return (
        <>
          {banner}
          <EmptyState icon="Person" title={W.emptyTitle} body={W.emptyBody} actionLabel={W.addPerson} onAction={() => router.push(ADD_PERSON_HREF)} />
        </>
      );
    }
    const people = shown.people;
    const inc = income(projection, shown.settings, peek.visibility("dock"))!;
    const tog = together(people, projection, peek.visibility("together"));
    const laneList = lanes(projection.people);
    return (
      <>
        {banner}
        {body && preview.error ? <InlineErrorBanner message={W.previewFailed} icon="Warning" /> : null}
        <div className={styles.layout}>
          <RetirementDock
            income={inc}
            roiBeforeBp={shown.settings.roiBeforeBp}
            roiAfterBp={shown.settings.roiAfterBp}
            onTax={() => openSheet({ kind: "tax" })}
            onDrag={(c) => setDrag((d) => ({ ...d, ...c }))}
            onRelease={release}
            peek={peekOf("dock")}
          >
            {wide ? <div className={styles.dockAdd}>{addPerson(people.length)}</div> : null}
          </RetirementDock>
          <div className={styles.main}>
            <RetirementChart chart={projection.chart} people={people} visibility={peek.visibility("chart")} peek={peekOf("chart")} />
            {tog ? <TogetherCard together={tog} peek={peekOf("together")} /> : null}
            <div className={styles.people}>
              {people.map((p, i) => {
                const r = projection.people.find((x) => x.personId === p.id) ?? projection.people[i]!;
                return (
                  <PersonCard
                    key={p.id}
                    position={p.position}
                    card={personCard(p, r, today, zone, peek.visibility(personGroup(p.id)))}
                    peek={peekOf(personGroup(p.id))}
                    balanceSpoken={balanceSpoken(p, peek.visibility(personGroup(p.id)))}
                    caption={balanceCaption(shown, p, now, zone)}
                    balanceDescription={cardDescription(shown, p, now, zone, peek.visibility(personGroup(p.id)))}
                    lane={laneList[projection.people.indexOf(r)] ?? laneList[i]!}
                    onSettings={() => openSheet({ kind: "settings", id: p.id })}
                    onBalance={() => openSheet(balanceSheet(p, false))}
                  />
                );
              })}
            </div>
            {/* Phone: right after the person cards, above the footnote. */}
            {wide ? null : <div className={styles.mainAdd}>{addPerson(people.length)}</div>}
            <div className={styles.assumptions}>
              <p>{W.assumptions}</p>
              {returnsChanged(shown.settings) ? (
                <Button variant="text" className={styles.pullLeft} onClick={() => release({ roiBeforeBp: RETIREMENT.DEFAULT_ROI_BEFORE_BP, roiAfterBp: RETIREMENT.DEFAULT_ROI_AFTER_BP })}>
                  {W.resetReturns(percent(RETIREMENT.DEFAULT_ROI_BEFORE_BP), percent(RETIREMENT.DEFAULT_ROI_AFTER_BP))}
                </Button>
              ) : null}
            </div>
          </div>
        </div>
        <RetirementSheets
          sheet={sheet}
          plan={shown}
          projection={projection}
          today={today}
          zone={zone}
          writer={writer}
          onSheet={openSheet}
          onClose={closeSheet}
          onCloseAll={closeAll}
          onError={fail}
          visibility={(id) => peek.visibility(personGroup(id))}
          deleteVisibility={amountVisibility(hideBalances)}
          access={access}
          now={now}
        />
      </>
    );
  })();

  return (
    <>
      <PageHeader title={W.title} />
      <div className={styles.screen}>{content}</div>
    </>
  );
}
