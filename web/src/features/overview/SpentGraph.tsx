"use client";

import { useState } from "react";
import { SPENDING_CHART, SPENDING_GRAPHS, type SpendingChartDisplay, type SpendingGraph } from "@/display";
import { IconButton, LineMark, OptionGroup, OptionRow, Sheet, SpendingChart } from "@/ui";
import { setSpendingGraph } from "./spendingGraph";
import styles from "./OverviewScreen.module.css";

/** The Spent card's graph (Android `SpentGraph`): its headline (the day pointed at, while scrubbing), the chart, its key. */
export function SpentGraph({ chart, graph }: { chart: SpendingChartDisplay; graph: Exclude<SpendingGraph, "none"> }) {
  const [scrub, setScrub] = useState<number | null>(null);
  const daily = graph === "daily";
  const readout = scrub === null ? null : daily ? chart.dailyAt(scrub) : chart.totalAt(scrub);
  const headline = readout ?? (daily ? chart.dailyHeadline : chart.totalHeadline);
  const description = daily ? chart.dailyDescription : chart.totalDescription;
  return (
    <div className={styles.graph}>
      {/* The slider says it; the empty line keeps the chart still when there's only a readout to show. */}
      <p className={`${styles.graphHeadline} num`} aria-hidden="true">
        {headline ?? "\u00a0"}
      </p>
      <SpendingChart
        values={daily ? chart.daily : chart.totals}
        days={chart.days}
        dayTicks={chart.dayTicks}
        bars={daily}
        compareTo={daily ? undefined : chart.previousTotals}
        scrub={scrub}
        onScrub={setScrub}
        label={description}
        valueText={readout ?? headline ?? description}
      />
      <div className={styles.graphKey} aria-hidden="true">
        {daily ? (
          SPENDING_CHART.dailyKey
        ) : (
          <>
            <span>
              <LineMark /> {chart.monthLabel}
            </span>
            {chart.previousLabel ? (
              <span>
                <LineMark dashed /> {chart.previousLabel}
              </span>
            ) : null}
          </>
        )}
      </div>
    </div>
  );
}

/** The gear and its sheet: a pick saves in this browser and closes. */
export function GraphPicker({ graph }: { graph: SpendingGraph }) {
  const [open, setOpen] = useState(false);
  return (
    <>
      <IconButton icon="Settings" label={SPENDING_CHART.settingsA11y} onClick={() => setOpen(true)} className={styles.gear} />
      <Sheet open={open} onOpenChange={setOpen} title={SPENDING_CHART.sheetTitle}>
        <OptionGroup label={SPENDING_CHART.sheetTitle}>
          {SPENDING_GRAPHS.map((g) => (
            <OptionRow
              key={g.id}
              title={g.title}
              subtitle={g.subtitle}
              selected={g.id === graph}
              onSelect={() => {
                setSpendingGraph(g.id);
                setOpen(false);
              }}
            />
          ))}
        </OptionGroup>
      </Sheet>
    </>
  );
}
