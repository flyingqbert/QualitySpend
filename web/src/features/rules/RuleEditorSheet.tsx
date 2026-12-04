"use client";

import { useId, useState, type ReactNode } from "react";
import type { RuleWriter } from "@/data/rules";
import type { Account, Category, Label } from "@/data/transactions";
import { accountDisplayName, RULE_FIELDS, RULE_WORDS, ruleDeleteBody, ruleOperators, ruleOpLabel, ruleSavedText } from "@/display";
import { Button, ConfirmDialog, FilterChip, Icon, LabeledSwitch, OptionGroup, OptionRow, SelectField, Sheet, TextField, useToast } from "@/ui";
import { isMacLike, matchShortcut, SAVE_FORM_SHORTCUT } from "@/ui/keys";
import { normalize, validate, type RuleEditorState } from "./ruleEditor";
import { RULES } from "./strings";
import styles from "./RulesScreen.module.css";

/**
 * Add / edit rule (Android `RuleEditorSheet`): When <field> <condition> <value> → Then <category> + <labels>; on/off;
 * apply to past. A dialog from 640px, a bottom sheet below. The category list is its own picker sheet (Android's step
 * inside the sheet), so the editor stays one screen tall. Save checks `RuleDraft.problems` first; a `duplicate_rule`
 * is said under the value, where the fix is. Enter in the value, or Ctrl/⌘+Enter anywhere, saves.
 */
export function RuleEditorSheet({
  initial,
  writer,
  categories,
  allCategories,
  labels,
  accounts,
  onClose,
  onDone,
}: {
  initial: RuleEditorState;
  writer: RuleWriter;
  /** The picker's categories (active, in order). */
  categories: readonly Category[];
  /** For the chosen category's name (an archived one too). */
  allCategories: readonly Category[];
  labels: readonly Label[];
  accounts: readonly Account[];
  onClose: () => void;
  /** Saved or deleted: close and say [message]. */
  onDone: (message: string) => void;
}) {
  const [e, setE] = useState(initial);
  const [saving, setSaving] = useState(false);
  const [picking, setPicking] = useState(false);
  const [confirmDelete, setConfirmDelete] = useState(false);
  const toast = useToast();
  const id = useId();
  const change = (next: Partial<RuleEditorState>) => setE((prev) => normalize(prev, { ...prev, ...next }));
  const isNew = e.ruleId === null;

  const save = async () => {
    if (saving) return;
    const { editor: checked, draft } = validate(e);
    setE(checked);
    if (!draft) return;
    setSaving(true);
    const r = checked.ruleId === null ? await writer.create(draft, checked.applyToPast) : await writer.update(checked.ruleId, draft, checked.applyToPast);
    setSaving(false);
    if (r.ok) onDone(ruleSavedText(r.value.applied ? r.value.applied.updated : null));
    else if (r.error.kind === "duplicate_rule") setE((x) => ({ ...x, valueError: RULE_WORDS.errorDuplicate }));
    else toast.show({ message: r.error.message });
  };

  const remove = async () => {
    const ruleId = e.ruleId;
    if (ruleId === null) return;
    setConfirmDelete(false);
    onClose();
    const r = await writer.delete(ruleId);
    toast.show({ message: r.ok ? RULE_WORDS.deleted : r.error.message });
  };

  const chosen = e.categoryId ? (allCategories.find((c) => c.id === e.categoryId)?.name ?? RULE_WORDS.noCategory) : RULE_WORDS.noCategory;
  const formId = `${id}-rule`;
  // What the confirmation names: the value as typed (Android), an account rule's account by name.
  const ruleAccount = e.field === "account" ? accounts.find((a) => a.id === e.value) : undefined;
  const deleteName = ruleAccount ? accountDisplayName(ruleAccount) : e.value;

  return (
    <>
      <Sheet
        open
        onOpenChange={(o) => (o ? undefined : onClose())}
        title={isNew ? RULES.newTitle : RULES.editTitle}
        footer={
          <div className={styles.footer}>
            <Button type="submit" form={formId} variant="primary" fullWidth loading={saving} loadingText={RULES.saving}>
              {RULES.save}
            </Button>
            {isNew ? null : (
              <Button variant="text" icon="Trash" muted fullWidth onClick={() => setConfirmDelete(true)}>
                {RULES.delete}
              </Button>
            )}
          </div>
        }
      >
        <form
          id={formId}
          noValidate
          className={styles.form}
          onSubmit={(ev) => {
            ev.preventDefault();
            void save();
          }}
          onKeyDown={(ev) => {
            if (matchShortcut([SAVE_FORM_SHORTCUT], ev, { mac: isMacLike(navigator.userAgent) })) {
              ev.preventDefault();
              void save();
            }
          }}
        >
          <h3 className={styles.sectionTitle}>{RULES.when}</h3>
          <ChipGroup label={RULES.field}>
            {RULE_FIELDS.map((f) => (
              <FilterChip key={f.wire} label={f.label} selected={e.field === f.wire} onClick={() => change({ field: f.wire })} />
            ))}
          </ChipGroup>
          <ChipGroup label={RULES.operator}>
            {ruleOperators(e.field).map((op) => (
              <FilterChip key={op} label={ruleOpLabel(op)} selected={e.op === op} onClick={() => change({ op })} />
            ))}
          </ChipGroup>
          {e.field === "account" ? (
            <div className={styles.block}>
              <span className={styles.fieldLabel}>{RULES.valueAccount}</span>
              {accounts.length ? (
                <OptionGroup label={RULES.valueAccount}>
                  {accounts.map((a) => (
                    <OptionRow key={a.id} title={accountDisplayName(a)} selected={e.value === a.id} onSelect={() => change({ value: a.id })} />
                  ))}
                </OptionGroup>
              ) : (
                <p className={styles.hint}>{RULES.noAccounts}</p>
              )}
              {e.valueError ? <ErrorLine text={e.valueError} /> : null}
            </div>
          ) : (
            <TextField
              label={RULES.value}
              value={e.value}
              onValueChange={(value) => change({ value })}
              placeholder={e.field === "amount" ? RULES.valueAmountPlaceholder : RULES.valueTextPlaceholder}
              prefix={e.field === "amount" ? "$" : undefined}
              inputMode={e.field === "amount" ? "decimal" : undefined}
              autoCapitalize="off"
              autoCorrect="off"
              spellCheck={false}
              autoComplete="off"
              error={e.valueError ?? undefined}
              // A new rule's value is the one thing to type (field and condition have defaults).
              autoFocus={isNew && e.value === ""}
            />
          )}
          <hr className={styles.divider} />
          <h3 className={styles.sectionTitle}>{RULES.then}</h3>
          <SelectField label={RULES.category} value={chosen} placeholder={e.categoryId === null} onClick={() => setPicking(true)} />
          <div className={styles.block}>
            {labels.length ? (
              <ChipGroup label={RULES.labels}>
                {labels.map((l) => (
                  <FilterChip
                    key={l.id}
                    label={l.name}
                    icon="Tag"
                    selected={e.labelIds.includes(l.id)}
                    onClick={() => change({ labelIds: e.labelIds.includes(l.id) ? e.labelIds.filter((x) => x !== l.id) : [...e.labelIds, l.id] })}
                  />
                ))}
              </ChipGroup>
            ) : (
              <>
                <span className={styles.fieldLabel}>{RULES.labels}</span>
                <p className={styles.hint}>{RULES.noLabels}</p>
              </>
            )}
            {e.thenError ? <ErrorLine text={e.thenError} /> : null}
          </div>
          <hr className={styles.divider} />
          <LabeledSwitch label={RULES.enabled} checked={e.enabled} onCheckedChange={(enabled) => change({ enabled })} />
          <LabeledSwitch label={RULES.applyPast} description={RULES.applyPastHint} checked={e.applyToPast} onCheckedChange={(applyToPast) => change({ applyToPast })} />
        </form>
      </Sheet>
      <Sheet open={picking} onOpenChange={setPicking} title={RULES.pickCategory}>
        <OptionGroup label={RULES.category}>
          {categories.map((c) => (
            <OptionRow
              key={c.id}
              title={c.name}
              selected={e.categoryId === c.id}
              onSelect={() => {
                change({ categoryId: c.id });
                setPicking(false);
              }}
            />
          ))}
          <OptionRow
            title={RULE_WORDS.noCategory}
            selected={e.categoryId === null}
            onSelect={() => {
              change({ categoryId: null });
              setPicking(false);
            }}
          />
        </OptionGroup>
      </Sheet>
      <ConfirmDialog
        open={confirmDelete}
        onOpenChange={setConfirmDelete}
        title={RULES.deleteTitle}
        body={ruleDeleteBody(deleteName)}
        confirmLabel={RULES.delete}
        dismissLabel={RULES.cancel}
        onConfirm={() => void remove()}
      />
    </>
  );
}

/** A labelled row of chips (Android's FieldLabel + FlowRow). */
function ChipGroup({ label, children }: { label: string; children: ReactNode }) {
  const id = useId();
  return (
    <div className={styles.block}>
      <span className={styles.fieldLabel} id={id}>
        {label}
      </span>
      <div role="group" aria-labelledby={id} className={styles.chips}>
        {children}
      </div>
    </div>
  );
}

function ErrorLine({ text }: { text: string }) {
  return (
    <p className={styles.error} role="alert">
      <Icon name="Warning" size={14} />
      {text}
    </p>
  );
}
