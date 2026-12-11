"use client";

import { storedKeySet, useStoredKeySet } from "@/data/storedKeySet";
import { SPENDING_GRAPH_DEFAULT, SPENDING_GRAPH_KEY, SPENDING_GRAPHS, type SpendingGraph } from "@/display";

/**
 * Port of `:shared` `SpendingGraphStore` on localStorage: which graph the Spent card shows in this browser, one id in a
 * JSON array under `spending_graph`. Nothing stored, or an id this version doesn't know, is the running total.
 */
const store = storedKeySet(SPENDING_GRAPH_KEY);

export const setSpendingGraph = (graph: SpendingGraph): void => store.write([graph]);

export function useSpendingGraph(): SpendingGraph {
  const keys = useStoredKeySet(store);
  return SPENDING_GRAPHS.find((g) => keys.has(g.id))?.id ?? SPENDING_GRAPH_DEFAULT;
}
