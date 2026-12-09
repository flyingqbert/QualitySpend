"use client";

import { keepPreviousData, useQuery, useQueryClient } from "@tanstack/react-query";
import { call, unwrap, type ApiResult } from "@/api/client";
import type { components } from "@/api/schema";
import { useApi } from "@/auth/SessionProvider";
import { billMonthWithAmount, billMonthWithBalance } from "@/display";

export type BillMonth = components["schemas"]["BillMonthDto"];
export type BillCard = BillMonth["cards"][number];
export type BillHistory = components["schemas"]["BillHistoryDto"];

/** Query keys (PLAN §7): `['bills', month]`, `['bills', 'history', typeId, month]`. */
export const billKeys = {
  all: ["bills"] as const,
  month: (month: string) => ["bills", month] as const,
  history: (typeId: string, month: string) => ["bills", "history", typeId, month] as const,
};

const isMonth = (d: unknown): d is BillMonth => !!d && typeof d === "object" && "cards" in d;

/**
 * `GET /v1/bills/{month}` (shared `BillsRepository.month`): the month's cards in their fixed order with the server's
 * totals and Left. Switching months keeps the last one on screen until the new one arrives.
 */
export function useBills(month: string) {
  const api = useApi();
  return useQuery({
    queryKey: billKeys.month(month),
    queryFn: ({ signal }) => unwrap(api.GET("/v1/bills/{month}", { params: { path: { month } }, signal })),
    placeholderData: keepPreviousData,
  });
}

/** `GET /v1/bill-types/{id}/chart?month=` (shared `history`): 12 months up to [month] and the server's average / high / low. */
export function useBillHistory(typeId: string | null, month: string) {
  const api = useApi();
  return useQuery({
    queryKey: billKeys.history(typeId ?? "", month),
    enabled: typeId !== null,
    queryFn: ({ signal }) => unwrap(api.GET("/v1/bill-types/{id}/chart", { params: { path: { id: typeId! }, query: { month } }, signal })),
  });
}

/** A card with [labelId] / [labelName] in place in every cached month. */
function patchLabel(month: BillMonth, typeId: string, labelId: string | null, labelName: string | null): BillMonth {
  return { ...month, cards: month.cards.map((c) => (c.typeId === typeId ? { ...c, labelId, labelName } : c)) };
}

/**
 * Ties a bill card to a label, or clears it (`PATCH /v1/bill-types/{id}`; shared `setLabel`). The card shows the new
 * label at once and goes back if the server says no (the caller shows `.message`); the months refetch afterwards,
 * since posted transactions with the label now fill the card in.
 */
export function useSetBillLabel() {
  const api = useApi();
  const qc = useQueryClient();
  return async (typeId: string, label: { id: string; name: string } | null): Promise<ApiResult<BillCard>> => {
    await qc.cancelQueries({ queryKey: billKeys.all });
    const before = new Map<string, BillCard>();
    for (const [key, data] of qc.getQueriesData<BillMonth>({ queryKey: billKeys.all })) {
      const card = isMonth(data) ? data.cards.find((c) => c.typeId === typeId) : undefined;
      if (card) before.set(JSON.stringify(key), card);
    }
    const set = (labelId: string | null, labelName: string | null) =>
      qc.setQueriesData<BillMonth>({ queryKey: billKeys.all }, (data) => (isMonth(data) ? patchLabel(data, typeId, labelId, labelName) : data));
    set(label?.id ?? null, label?.name ?? null);
    const r = await call(
      api.PATCH("/v1/bill-types/{id}", { params: { path: { id: typeId } }, body: label ? { labelId: label.id } : { clearLabel: true } }),
    );
    if (!r.ok) {
      for (const [key, data] of qc.getQueriesData<BillMonth>({ queryKey: billKeys.all })) {
        const old = before.get(JSON.stringify(key));
        if (old && isMonth(data)) qc.setQueryData<BillMonth>(key, patchLabel(data, typeId, old.labelId, old.labelName));
      }
    }
    void qc.invalidateQueries({ queryKey: billKeys.all });
    return r;
  };
}

/**
 * Sets one card's amount for [month] (`PUT /v1/bills/{month}/types/{id}`; shared `setAmount`), or with null removes
 * the bill amount typed in for it (`DELETE`; shared `removeAmount`). The card, its total and Left show the new amount
 * at once and go back if the server says no (the caller shows `.message`); then the server's month replaces it, and
 * every bills query refetches, since later months carry withholding and the chart has this month.
 */
export function useSetBillAmount() {
  const api = useApi();
  const qc = useQueryClient();
  return async (typeId: string, month: string, cents: number | null): Promise<ApiResult<BillMonth>> => {
    const key = billKeys.month(month);
    await qc.cancelQueries({ queryKey: billKeys.all });
    const before = qc.getQueryData<BillMonth>(key);
    if (before) qc.setQueryData<BillMonth>(key, billMonthWithAmount(before, typeId, cents));
    const params = { params: { path: { month, id: typeId } } };
    const r =
      cents === null
        ? await call(api.DELETE("/v1/bills/{month}/types/{id}", params))
        : await call(api.PUT("/v1/bills/{month}/types/{id}", { ...params, body: { amountCents: cents } }));
    if (r.ok) qc.setQueryData<BillMonth>(key, r.value);
    else if (before) qc.setQueryData<BillMonth>(key, before);
    void qc.invalidateQueries({ queryKey: billKeys.all });
    return r;
  };
}

/**
 * Sets the month's "Balance before", or with null clears it (`PUT /v1/bills/{month}/balance`; shared
 * `setBalanceBefore`). The balance and Left show at once and go back if the server says no (the caller shows
 * `.message`); then the server's month replaces it.
 */
export function useSetBillBalance() {
  const api = useApi();
  const qc = useQueryClient();
  return async (month: string, cents: number | null): Promise<ApiResult<BillMonth>> => {
    const key = billKeys.month(month);
    await qc.cancelQueries({ queryKey: key });
    const before = qc.getQueryData<BillMonth>(key);
    if (before) qc.setQueryData<BillMonth>(key, billMonthWithBalance(before, cents));
    const r = await call(api.PUT("/v1/bills/{month}/balance", { params: { path: { month } }, body: { balanceBeforeCents: cents } }));
    if (r.ok) qc.setQueryData<BillMonth>(key, r.value);
    else if (before) qc.setQueryData<BillMonth>(key, before);
    return r;
  };
}
