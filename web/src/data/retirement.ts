"use client";

import { keepPreviousData, useQuery, useQueryClient, type QueryClient } from "@tanstack/react-query";
import { useEffect, useState, useSyncExternalStore } from "react";
import { call, unwrap, type Api, type ApiResult } from "@/api/client";
import type { components } from "@/api/schema";
import { useApi } from "@/auth/SessionProvider";
import type { RetirementDraftLike } from "@/display/retirement";
import { addedNotice, linkOutcome, withLink, withoutLink, type RetirementLinkChange, type RetirementLinkOutcome, type RetirementLinkStep } from "@/display/retirementBalance";
import { overviewKeys, useRetirement } from "./overview";
import { SerialWriter } from "./serialWriter";

export type RetirementPlan = components["schemas"]["RetirementDto"];
export type RetirementPerson = components["schemas"]["RetirementPersonDto"];
export type RetirementSettings = components["schemas"]["RetirementSettingsDto"];
export type RetirementProjection = components["schemas"]["RetirementProjectionDto"];
export type RetirementPreviewBody = components["schemas"]["RetirementPreviewRequest"];
export type RetirementLinkResult = components["schemas"]["RetirementLinkResultDto"];
type PreviewPerson = components["schemas"]["RetirementPreviewPersonDto"];

/** The household fields a slider or the tax dialog changes. */
export type SettingsChange = Partial<RetirementSettings>;
/** The person fields an editor changes. */
export type PersonChange = Partial<Omit<RetirementPerson, "id" | "position" | "balanceUpdatedAt">>;

/** Changes shown before the server has them: what's being dragged, and saves still on their way. */
export interface RetirementOverrides {
  settings: SettingsChange;
  people: Readonly<Record<string, PersonChange>>;
}

export const NO_OVERRIDES: RetirementOverrides = { settings: {}, people: {} };

/** Query keys (PLAN §7): `['retirement']` (shared with the Overview card); previews under it, so a save refreshes them too. */
export const retirementKeys = {
  plan: overviewKeys.retirement,
  preview: (body: RetirementPreviewBody) => ["retirement", "preview", body] as const,
};

/** `GET /v1/retirement`: the plan and the server's projection. */
export const useRetirementPlan = useRetirement;

/** How long a drag or typing settles before asking for a preview (PLAN §9: ~150 ms while dragging). */
export const PREVIEW_DEBOUNCE_MS = 150;

export function mergeOverrides(a: RetirementOverrides, b: RetirementOverrides): RetirementOverrides {
  const people: Record<string, PersonChange> = { ...a.people };
  for (const [id, c] of Object.entries(b.people)) people[id] = { ...people[id], ...c };
  return { settings: { ...a.settings, ...b.settings }, people };
}

const PERSON_FIELDS = ["name", "birthMonth", "salaryCents", "contributionBp", "matchBp", "matchUpToBp", "pensionBp", "balanceCents", "stopWorkMonth", "withdrawalAge", "retirementYears", "contributionKind", "contributionMonthlyCents", "matchKind", "matchMonthlyCents"] as const;
const SETTINGS_FIELDS = ["roiBeforeBp", "roiAfterBp", "taxRateBp"] as const;

/**
 * The preview request for [overrides] on [plan]: only fields that differ from what's saved (so a save that has landed
 * drops out on its own), in a fixed order (the request is the query key). Null when nothing differs.
 */
export function previewBodyFor(plan: RetirementPlan, overrides: RetirementOverrides): RetirementPreviewBody | null {
  const settings: SettingsChange = {};
  for (const k of SETTINGS_FIELDS) {
    const v = overrides.settings[k];
    if (v !== undefined && v !== plan.settings[k]) settings[k] = v;
  }
  const people: PreviewPerson[] = [];
  for (const p of plan.people) {
    const c = overrides.people[p.id];
    if (!c) continue;
    const changed: PreviewPerson = { id: p.id };
    let any = false;
    for (const k of PERSON_FIELDS) {
      const v = c[k];
      if (v !== undefined && v !== p[k]) {
        (changed as Record<string, unknown>)[k] = v;
        any = true;
      }
    }
    if (any) people.push(changed);
  }
  if (Object.keys(settings).length === 0 && people.length === 0) return null;
  return { ...(Object.keys(settings).length ? { settings } : {}), people };
}

/** The plan's answers with [overrides] applied (the projection stays the plan's: the figures are the server's). */
export function withOverrides(plan: RetirementPlan, overrides: RetirementOverrides): RetirementPlan {
  return {
    ...plan,
    settings: { ...plan.settings, ...overrides.settings },
    people: plan.people.map((p) => (overrides.people[p.id] ? { ...p, ...overrides.people[p.id] } : p)),
  };
}

/** A saved person with no money in the preview: the household's figures without them (the delete dialog, the wizard). */
export function zeroedPerson(id: string): PreviewPerson {
  return { id, salaryCents: 0, contributionBp: 0, matchBp: 0, pensionBp: 0, balanceCents: 0, contributionMonthlyCents: 0, matchMonthlyCents: 0 };
}

/** Someone not added yet, every field (the wizard). */
export function newPreviewPerson(d: RetirementDraftLike): PreviewPerson {
  return {
    name: d.name.trim(),
    birthMonth: d.birthMonth,
    salaryCents: d.salaryCents,
    contributionBp: d.contributionBp,
    matchBp: d.matchBp,
    matchUpToBp: d.matchUpToBp,
    pensionBp: d.pensionBp,
    balanceCents: d.balanceCents,
    stopWorkMonth: d.stopWorkMonth,
    withdrawalAge: d.withdrawalAge,
    retirementYears: d.retirementYears,
    contributionKind: d.contributionKind,
    contributionMonthlyCents: d.contributionMonthlyCents,
    matchKind: d.matchKind,
    matchMonthlyCents: d.matchMonthlyCents,
  };
}

/**
 * The body once it has stopped changing for [ms]; [immediate] settles at once (a slider let go, a tap-save editor).
 * A body with the same content as the last doesn't restart the wait. Null until the first body settles (a body
 * there on mount waits too, unless [immediate]).
 */
export function useSettled<T>(body: T, ms: number, immediate = false): T | null {
  const [settled, setSettled] = useState<T | null>(immediate ? body : null);
  const key = JSON.stringify(body);
  useEffect(() => {
    if (immediate) {
      setSettled(body);
      return;
    }
    const t = setTimeout(() => setSettled(body), ms);
    return () => clearTimeout(t);
    // The key is the body's content: a new object with the same fields doesn't restart the wait.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [key, immediate, ms]);
  return immediate ? body : settled;
}

/**
 * `POST /v1/retirement/preview` (gap 5): the saved plan with [body]'s changes applied, as the server would project it,
 * nothing saved. Debounced; each request is its own query (keyed by the body), so an older answer arriving late lands
 * in its own cache entry and never replaces the one on screen. The last answer stays while the next one loads.
 */
export function useRetirementPreview(body: RetirementPreviewBody | null, opts: { immediate?: boolean; debounceMs?: number } = {}) {
  const api = useApi();
  const settled = useSettled(body, opts.debounceMs ?? PREVIEW_DEBOUNCE_MS, opts.immediate ?? false);
  const query = useQuery({
    queryKey: retirementKeys.preview(settled ?? {}),
    enabled: settled !== null,
    queryFn: ({ signal }) => unwrap(api.POST("/v1/retirement/preview", { body: settled!, signal })),
    placeholderData: keepPreviousData,
    retry: false,
    staleTime: 60_000,
  });
  return { data: body === null ? null : (query.data ?? null), error: body === null ? null : query.error, settled: settled !== null && JSON.stringify(settled) === JSON.stringify(body) && !query.isPlaceholderData };
}

const writers = new WeakMap<QueryClient, RetirementWriter>();

/** The retirement writer for this query cache. */
export function useRetirementWriter(): RetirementWriter {
  const api = useApi();
  const qc = useQueryClient();
  let w = writers.get(qc);
  if (!w || w.api !== api) {
    w = new RetirementWriter(api, qc);
    writers.set(qc, w);
  }
  return w;
}

/** The changes saved but not yet back from the server (re-renders when they change). */
export function usePendingOverrides(w: RetirementWriter): RetirementOverrides {
  return useSyncExternalStore(w.subscribe, w.getPending, w.getPending);
}

/**
 * Mirrors the shared `RetirementRepository` for the web cache. Settings and person edits show at once (the answers
 * as overrides on the plan, the figures from a preview of them) and go back if the server says no, unless a newer
 * edit changed the same field since. Writes go out one at a time, in order; once none is in flight the plan (and its
 * previews, and the Overview card) refetch and the landed changes drop out. Adding and deleting a person wait for the
 * server (the figures can't be shown before it has them).
 */
export class RetirementWriter {
  private pending: RetirementOverrides = NO_OVERRIDES;
  private listeners = new Set<() => void>();
  private serial = new SerialWriter(() => void this.refresh());
  private tail: Promise<unknown> = Promise.resolve();

  constructor(
    readonly api: Api,
    private readonly qc: QueryClient,
  ) {}

  subscribe = (l: () => void) => {
    this.listeners.add(l);
    return () => this.listeners.delete(l);
  };

  getPending = () => this.pending;

  private setPending(p: RetirementOverrides) {
    this.pending = p;
    for (const l of this.listeners) l();
  }

  /** Refetches the plan (and its previews), then forgets the changes it now holds. */
  async refresh(): Promise<void> {
    await this.qc.invalidateQueries({ queryKey: retirementKeys.plan });
    const plan = this.qc.getQueryData<RetirementPlan>(retirementKeys.plan);
    if (!plan || this.serial.inFlight > 0) return;
    const body = previewBodyFor(plan, this.pending);
    if (!body) return this.setPending(NO_OVERRIDES);
    // Keep only what still differs from the saved plan.
    const people: Record<string, PersonChange> = {};
    for (const p of body.people ?? []) {
      const { id, ...rest } = p;
      people[id!] = rest as PersonChange;
    }
    this.setPending({ settings: (body.settings ?? {}) as SettingsChange, people });
  }

  /** Every write sent so far has landed (or failed). */
  async whenIdle(): Promise<void> {
    while (this.serial.inFlight > 0) await this.tail;
  }

  private send<T>(fn: () => Promise<ApiResult<T>>): Promise<ApiResult<T>> {
    const r = this.serial.run(fn);
    this.tail = r.catch(() => undefined);
    return r;
  }

  /** A return slider let go, Reset returns, or a tax rate. */
  async updateSettings(change: SettingsChange): Promise<ApiResult<RetirementSettings>> {
    this.setPending(mergeOverrides(this.pending, { settings: change, people: {} }));
    const r = await this.send(() => call(this.api.PATCH("/v1/retirement/settings", { body: change })));
    if (!r.ok) {
      const settings = { ...this.pending.settings };
      for (const k of Object.keys(change) as (keyof SettingsChange)[]) if (settings[k] === change[k]) delete settings[k];
      this.setPending({ ...this.pending, settings });
    }
    this.serial.settled();
    return r;
  }

  /** An editor's change to one person (only the fields given are sent; a balance is always stamped as updated today). */
  async updatePerson(id: string, change: PersonChange): Promise<ApiResult<RetirementPerson>> {
    this.setPending(mergeOverrides(this.pending, { settings: {}, people: { [id]: change } }));
    const r = await this.send(() => call(this.api.PATCH("/v1/retirement/people/{id}", { params: { path: { id } }, body: change })));
    if (!r.ok) {
      const mine = { ...this.pending.people[id] };
      for (const k of Object.keys(change) as (keyof PersonChange)[]) if (mine[k] === change[k]) delete mine[k];
      const people = { ...this.pending.people, [id]: mine };
      if (Object.keys(mine).length === 0) delete people[id];
      this.setPending({ ...this.pending, people });
    }
    this.serial.settled();
    return r;
  }

  /** Add a person (not optimistic: the server assigns the id and the position). Resolves once the plan has them. */
  async addPerson(d: RetirementDraftLike): Promise<ApiResult<RetirementPerson>> {
    const r = await this.send(() => call(this.api.POST("/v1/retirement/people", { body: { ...newPreviewPerson(d), name: d.name.trim() } as components["schemas"]["CreateRetirementPersonRequest"] })));
    if (r.ok) await this.refresh();
    else this.serial.settled();
    return r;
  }

  /**
   * Ticks [accountId] to count toward [personId]'s balance (owner only; idempotent): shared `RetirementRepository.link`.
   * An account that counted for the other person moves; if it was their last, their balance is typed in again. Shown at
   * once (the tick and the totals, worked out like the server: `withLink`), the server's plan replaces it on success,
   * and a failure puts the plan back (unless a newer tick changed it since) and refetches: someone else may have linked
   * it (409 `account_taken`). Resolves to what changed, for the toast and Undo (`linkOutcome`).
   */
  link(personId: string, accountId: string): Promise<ApiResult<RetirementLinkChange>> {
    return this.changeLink(
      (p) => withLink(p, personId, accountId, new Date().toISOString())?.plan ?? null,
      () => call(this.api.PUT("/v1/retirement/people/{id}/accounts/{accountId}", { params: { path: { id: personId, accountId } } })),
    );
  }

  /** Unticks it (idempotent). The person's last account: their balance is typed in again at the synced total. */
  unlink(personId: string, accountId: string): Promise<ApiResult<RetirementLinkChange>> {
    return this.changeLink(
      (p) => withoutLink(p, personId, accountId)?.plan ?? null,
      () => call(this.api.DELETE("/v1/retirement/people/{id}/accounts/{accountId}", { params: { path: { id: personId, accountId } } })),
    );
  }

  /**
   * One tick at a time, start to finish (shared `linkLock`): the plan before it, its optimistic plan, the request and
   * any rollback all run in the write queue, so a queued tick is applied on top of the one before it once that one has
   * its answer (never shown early and wiped by it), and a failed tick only ever rolls back its own change.
   */
  private async changeLink(optimistic: (p: RetirementPlan) => RetirementPlan | null, request: () => Promise<ApiResult<RetirementLinkResult>>): Promise<ApiResult<RetirementLinkChange>> {
    const r = await this.send<RetirementLinkChange>(async () => {
      await this.qc.cancelQueries({ queryKey: retirementKeys.plan, exact: true });
      const before = this.qc.getQueryData<RetirementPlan>(retirementKeys.plan);
      const next = before ? optimistic(before) : null;
      // What the cache holds (structural sharing may keep parts of the old plan): a rollback checks it's still this.
      const mine = next ? this.qc.setQueryData(retirementKeys.plan, next) : undefined;
      const res = await request();
      if (res.ok) {
        const { change, ...plan } = res.value;
        this.qc.setQueryData(retirementKeys.plan, plan);
        return { ok: true, value: { movedFrom: change.movedFrom ?? null, releasedPersonId: change.releasedPersonId ?? null } };
      }
      // Only if nothing newer replaced it (a refetch); the refresh once idle shows who has the account now.
      if (mine && this.qc.getQueryData(retirementKeys.plan) === mine) this.qc.setQueryData(retirementKeys.plan, before);
      return res;
    });
    this.serial.settled();
    return r;
  }

  /**
   * The Add person wizard's Save (shared `addPersonAndLink`): [addPerson] with the ticked, clamped sum, then one [link]
   * per ticked account. A failed create is the error; a failed link doesn't stop the others, the person stays typed at
   * the ticked sum (the Balance editor can retry), and the first failure's message is the notice. Otherwise the notice
   * is the last move's toast with its Undo.
   */
  async addPersonAndLink(d: RetirementDraftLike, accountIds: readonly string[]): Promise<ApiResult<{ person: RetirementPerson; notice: RetirementLinkOutcome | null }>> {
    const created = await this.addPerson(d);
    if (!created.ok) return created;
    const id = created.value.id;
    const steps: RetirementLinkStep[] = [];
    for (const accountId of accountIds) {
      const r = await this.link(id, accountId);
      if (!r.ok) steps.push({ error: r.error.message, outcome: null });
      else {
        const after = this.qc.getQueryData<RetirementPlan>(retirementKeys.plan);
        steps.push({ error: null, outcome: after ? linkOutcome(after, id, accountId, true, r.value) : null });
      }
    }
    const person = this.qc.getQueryData<RetirementPlan>(retirementKeys.plan)?.people.find((p) => p.id === id) ?? created.value;
    return { ok: true, value: { person, notice: addedNotice(steps) } };
  }

  /** Delete a person. Resolves once the plan no longer has them. */
  async deletePerson(id: string): Promise<ApiResult<null>> {
    const r = await this.send(() => call(this.api.DELETE("/v1/retirement/people/{id}", { params: { path: { id } } })));
    if (r.ok) {
      const people = { ...this.pending.people };
      delete people[id];
      this.setPending({ ...this.pending, people });
      await this.refresh();
    } else this.serial.settled();
    return r.ok ? { ok: true, value: null } : r;
  }
}
