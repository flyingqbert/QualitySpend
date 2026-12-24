"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import { call } from "@/api/client";
import { useApi } from "@/auth/SessionProvider";
import { DEV_OPTIONS_TEXT } from "@/display";
import { Button, LabeledSwitch, ListCard, Sheet, useToast } from "@/ui";
import styles from "./AccountsScreen.module.css";

/**
 * Dev builds against a local API only (Android's `DevToolsSection` + `DevResetSheet`, on Developer options): Remove all transactions, then
 * re-sync every bank from the start; optionally remove every rule and label too. Callers render this only behind an
 * inline `process.env.NEXT_PUBLIC_DEV_AUTH === "1"` check, so production builds drop it with its strings (the bundle
 * check in `pnpm build` proves it). The server 404s `/v1/dev/reset` anywhere but local anyway.
 */
export function DevTools() {
  const [open, setOpen] = useState(false);
  const reset = useDevReset();
  return (
    <section aria-labelledby="dev-tools-title" className={styles.section}>
      <h2 id="dev-tools-title" className={styles.sectionTitle}>
        {DEV_OPTIONS_TEXT.debugBuild}
      </h2>
      <Button icon="Trash" fullWidth onClick={() => setOpen(true)}>
        Remove all transactions…
      </Button>
      <p className={styles.caption}>Deletes them here and syncs your banks again from the start. Local backend only.</p>
      <DevResetSheet
        open={open}
        onOpenChange={(o) => {
          if (!reset.isPending) setOpen(o);
        }}
        running={reset.isPending}
        onConfirm={(form) => reset.mutate(form, { onSuccess: () => setOpen(false) })}
      />
    </section>
  );
}

export interface DevResetForm {
  removeRules: boolean;
  removeLabels: boolean;
}

/** The sheet (also drawn inline by tests). */
export function DevResetSheet({
  open,
  onOpenChange,
  running,
  onConfirm,
  inline,
}: {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  running: boolean;
  onConfirm: (form: DevResetForm) => void;
  inline?: boolean;
}) {
  const [form, setForm] = useState<DevResetForm>({ removeRules: false, removeLabels: false });
  return (
    <Sheet
      open={open}
      onOpenChange={(o) => {
        if (!o) setForm({ removeRules: false, removeLabels: false });
        onOpenChange(o);
      }}
      title="Remove all transactions"
      subtitle="Dev build · local backend only"
      inline={inline}
      footer={
        <Button variant="primary" icon="Trash" fullWidth loading={running} loadingText="Removing and re-syncing…" onClick={() => onConfirm(form)}>
          Remove and re-sync
        </Button>
      }
    >
      <div className={styles.settings}>
        <p className={styles.bodyText}>
          Every transaction is deleted with its category, labels, note and splits. Then each bank syncs from the start, so rules and Plaid
          categorize them fresh. Bank connections, categories and budgets stay.
        </p>
        <ListCard>
          <div className={styles.switchRow}>
            <LabeledSwitch
              label="Also remove all rules"
              description="Every re-synced purchase lands in Needs review"
              checked={form.removeRules}
              disabled={running}
              onCheckedChange={(removeRules) => setForm((f) => ({ ...f, removeRules }))}
            />
          </div>
          <div className={styles.switchRow}>
            <LabeledSwitch
              label="Also remove all labels"
              description="Deletes the labels themselves, not just their use"
              checked={form.removeLabels}
              disabled={running}
              onCheckedChange={(removeLabels) => setForm((f) => ({ ...f, removeLabels }))}
            />
          </div>
        </ListCard>
      </div>
    </Sheet>
  );
}

/** Android's `accounts_dev_reset_done` / `accounts_dev_reset_failed`. */
export function devResetMessage(r: { removed: number; added: number; failedConnections: number }): string {
  const done = `Removed ${r.removed} transactions, synced ${r.added}.`;
  if (r.failedConnections <= 0) return done;
  return `${done} ${r.failedConnections} ${r.failedConnections === 1 ? "bank" : "banks"} couldn’t sync.`;
}

/** `POST /v1/dev/reset`; on success every cached list is stale (all rows are new), so everything reloads. */
function useDevReset() {
  const api = useApi();
  const qc = useQueryClient();
  const toast = useToast();
  return useMutation({
    mutationFn: async (form: DevResetForm) => {
      const r = await call(api.POST("/v1/dev/reset", { body: form }));
      if (!r.ok) throw r.error;
      return r.value;
    },
    onSuccess: (r) => {
      void qc.invalidateQueries();
      toast.show({ message: devResetMessage(r) });
    },
    onError: (e) => toast.show({ message: e.message }),
  });
}
