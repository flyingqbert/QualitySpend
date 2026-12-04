"use client";

import { useLayoutEffect, useMemo, useRef, useState, type PointerEvent as ReactPointerEvent } from "react";
import { manageOrder, useAllCategories, useCategoryWriter, type CategoryWriter } from "@/data/categories";
import type { Category } from "@/data/transactions";
import { categoryCaption, categoryMovedText } from "@/display";
import { PageHeader } from "@/shell/AppShell";
import { Button, EmptyState, ErrorState, IconButton, InfoNote, InlineErrorBanner, ListCard, NavigationRow, Sheet, SkeletonList, useToast } from "@/ui";
import { afterSaveError, CategoryFormFields, EMPTY_FORM, formFrom, validateForm, type CategoryFormState } from "./CategoryForm";
import { CATEGORIES } from "./strings";
import styles from "./ManageCategoriesScreen.module.css";

/** Which dialog is open: New category, or editing one (with its name as it was when opened). */
type Dialog = { kind: "new" } | { kind: "edit"; id: string; originalName: string } | null;

/** [ids] with [id] moved [delta] places (unchanged at the ends). */
export function moved(ids: readonly string[], id: string, delta: number): string[] {
  const from = ids.indexOf(id);
  const to = from + delta;
  if (from < 0 || to < 0 || to >= ids.length) return [...ids];
  const out = [...ids];
  out.splice(to, 0, ...out.splice(from, 1));
  return out;
}

/** Where a dragged row lands: before the first other row whose middle is below the pointer. */
export function dropIndex(middles: readonly number[], y: number): number {
  const i = middles.findIndex((m) => y < m);
  return i < 0 ? middles.length : i;
}

/**
 * Manage categories (`/categories/`; Android `ManageCategoriesScreen`): the active categories in picker and Budgets
 * order, then the archived ones. A row opens its editor (name, budget, rollover, Archive) in a dialog; New category
 * opens the same form. Reorder (like Android) shows Move up / Move down on each row, and the rows can be dragged too.
 * Every change shows at once and goes back if the server says no.
 */
export function ManageCategoriesScreen() {
  const query = useAllCategories();
  const writer = useCategoryWriter();
  const toast = useToast();
  const [reordering, setReordering] = useState(false);
  const [dialog, setDialog] = useState<Dialog>(null);
  const [announcement, setAnnouncement] = useState("");
  const { active, archived } = useMemo(() => manageOrder(query.data ?? []), [query.data]);
  const all = query.data ?? [];

  const restore = async (c: Category, announce = true) => {
    const r = await writer.setArchived(c.id, false);
    if (!r.ok) toast.show({ message: r.error.message });
    else if (announce) toast.show({ message: CATEGORIES.restored(c.name) });
  };

  const archive = async (c: Category) => {
    setDialog(null);
    const r = await writer.setArchived(c.id, true);
    if (!r.ok) toast.show({ message: r.error.message });
    else toast.show({ message: CATEGORIES.archivedMsg(c.name), actionLabel: CATEGORIES.undo, onAction: () => void restore(c, false) });
  };

  const body = (() => {
    if (!query.data) {
      return query.error ? (
        <ErrorState message={query.error.readMessage} onRetry={() => void query.refetch()} retrying={query.isFetching} />
      ) : (
        <SkeletonList rows={6} label={CATEGORIES.loading} />
      );
    }
    if (active.length === 0 && archived.length === 0) {
      return <EmptyState icon="Categories" title={CATEGORIES.emptyTitle} body={CATEGORIES.emptyBody} actionLabel={CATEGORIES.newCategory} onAction={() => setDialog({ kind: "new" })} />;
    }
    return (
      <>
        {query.error ? <InlineErrorBanner message={query.error.readMessage} onRetry={() => void query.refetch()} /> : null}
        <section className={styles.section} aria-labelledby="categories-active">
          <h2 id="categories-active" className={styles.sectionTitle}>
            {CATEGORIES.active}
          </h2>
          {active.length ? (
            reordering ? (
              <ReorderList categories={active} writer={writer} onAnnounce={setAnnouncement} onError={(m) => toast.show({ message: m })} />
            ) : (
              <ListCard as="ul" aria-labelledby="categories-active">
                {active.map((c) => (
                  <li key={c.id}>
                    <NavigationRow title={c.name} subtitle={categoryCaption(c)} onClick={() => setDialog({ kind: "edit", id: c.id, originalName: c.name })} />
                  </li>
                ))}
              </ListCard>
            )
          ) : null}
          <Button variant="secondary" emphasis icon="Plus" fullWidth onClick={() => setDialog({ kind: "new" })}>
            {CATEGORIES.newCategory}
          </Button>
        </section>
        {archived.length ? (
          <section className={styles.section} aria-labelledby="categories-archived">
            <h2 id="categories-archived" className={styles.sectionTitle}>
              {CATEGORIES.archived}
            </h2>
            <ListCard as="ul" aria-labelledby="categories-archived">
              {archived.map((c) => (
                <li key={c.id} className={styles.archivedRow}>
                  <span className={styles.rowText}>
                    <span className={styles.archivedName}>{c.name}</span>
                    <span className={styles.caption}>{categoryCaption(c)}</span>
                  </span>
                  <Button variant="text" aria-label={CATEGORIES.restoreNamed(c.name)} onClick={() => void restore(c)}>
                    {CATEGORIES.restore}
                  </Button>
                </li>
              ))}
            </ListCard>
          </section>
        ) : null}
      </>
    );
  })();

  const editing = dialog?.kind === "edit" ? all.find((c) => c.id === dialog.id) : undefined;
  return (
    <>
      <PageHeader
        title={CATEGORIES.title}
        actions={
          active.length > 1 ? (
            <Button variant={reordering ? "primary" : "secondary"} onClick={() => setReordering((r) => !r)}>
              {reordering ? CATEGORIES.done : CATEGORIES.reorder}
            </Button>
          ) : null
        }
      />
      <div className={styles.page}>
        <p className={styles.intro}>{reordering ? CATEGORIES.reorderHint : CATEGORIES.intro}</p>
        {body}
        <p role="status" className="visually-hidden">
          {announcement}
        </p>
      </div>
      <NewCategoryDialog
        open={dialog?.kind === "new"}
        onClose={() => setDialog(null)}
        all={all}
        writer={writer}
        onCreated={(c) => {
          setDialog(null);
          toast.show({ message: CATEGORIES.created(c.name) });
        }}
        onUseExisting={(e) => setDialog({ kind: "edit", id: e.id, originalName: e.name })}
      />
      {dialog?.kind === "edit" && editing ? (
        <EditCategoryDialog
          key={editing.id}
          category={editing}
          originalName={dialog.originalName}
          all={all}
          writer={writer}
          onClose={() => setDialog(null)}
          onSaved={(c) => {
            setDialog(null);
            toast.show({ message: CATEGORIES.saved(c.name) });
          }}
          onArchive={() => void archive(editing)}
        />
      ) : null}
    </>
  );
}

// ---------- Reorder: Move up / Move down on each row, or drag ----------

function ReorderList({
  categories,
  writer,
  onAnnounce,
  onError,
}: {
  categories: readonly Category[];
  writer: CategoryWriter;
  onAnnounce: (text: string) => void;
  onError: (message: string) => void;
}) {
  const ids = categories.map((c) => c.id);
  const byId = new Map(categories.map((c) => [c.id, c]));
  /** While dragging: the order on screen (sent when the row is let go). */
  const [dragOrder, setDragOrder] = useState<string[] | null>(null);
  const [dragging, setDragging] = useState<string | null>(null);
  const drag = useRef<{ id: string; start: string[]; pointerId: number } | null>(null);
  const list = useRef<HTMLDivElement>(null);
  /** After a keyboard move, focus follows the row (its other arrow once it reaches an end). */
  const refocus = useRef<{ id: string; dir: "up" | "down" } | null>(null);
  const order = dragOrder ?? ids;

  useLayoutEffect(() => {
    const f = refocus.current;
    if (!f) return;
    refocus.current = null;
    const button = (dir: "up" | "down") => list.current?.querySelector<HTMLButtonElement>(`[data-move="${CSS.escape(f.id)}:${dir}"]`);
    const same = button(f.dir);
    (same && !same.disabled ? same : button(f.dir === "up" ? "down" : "up"))?.focus();
  });

  const commit = async (next: string[], id: string) => {
    const name = byId.get(id)?.name ?? "";
    onAnnounce(categoryMovedText(name, next.indexOf(id) + 1, next.length));
    const r = await writer.reorder(next);
    if (!r.ok) onError(r.error.message);
  };

  const move = (id: string, delta: number) => {
    const next = moved(ids, id, delta);
    if (next.join() === ids.join()) return;
    refocus.current = { id, dir: delta < 0 ? "up" : "down" };
    void commit(next, id);
  };

  const onPointerDown = (e: ReactPointerEvent<HTMLElement>, id: string) => {
    if (e.button !== 0 || drag.current) return;
    e.currentTarget.setPointerCapture(e.pointerId);
    drag.current = { id, start: ids, pointerId: e.pointerId };
    setDragOrder(ids);
    setDragging(id);
  };
  const onPointerMove = (e: ReactPointerEvent<HTMLElement>) => {
    const d = drag.current;
    if (!d || e.pointerId !== d.pointerId || !list.current) return;
    const rows = [...list.current.querySelectorAll<HTMLElement>("[data-category]")].filter((r) => r.dataset.category !== d.id);
    const middles = rows.map((r) => {
      const box = r.getBoundingClientRect();
      return box.top + box.height / 2;
    });
    const at = dropIndex(middles, e.clientY);
    const others = rows.map((r) => r.dataset.category!);
    const next = [...others.slice(0, at), d.id, ...others.slice(at)];
    setDragOrder((cur) => (cur && cur.join() === next.join() ? cur : next));
  };
  const onPointerEnd = (e: ReactPointerEvent<HTMLElement>, cancelled: boolean) => {
    const d = drag.current;
    if (!d || e.pointerId !== d.pointerId) return;
    drag.current = null;
    const next = dragOrder ?? d.start;
    setDragOrder(null);
    setDragging(null);
    if (!cancelled && next.join() !== d.start.join()) void commit(next, d.id);
  };

  return (
    <div ref={list}>
      <ListCard as="ul" aria-labelledby="categories-active" className={styles.reorderList}>
        {order.map((id, i) => {
          const c = byId.get(id);
          if (!c) return null;
          return (
            <li key={id} data-category={id} className={[styles.reorderRow, dragging === id && styles.dragging].filter(Boolean).join(" ")}>
              <span
                className={styles.grab}
                title={CATEGORIES.dragHint}
                onPointerDown={(e) => onPointerDown(e, id)}
                onPointerMove={onPointerMove}
                onPointerUp={(e) => onPointerEnd(e, false)}
                onPointerCancel={(e) => onPointerEnd(e, true)}
              >
                <span className={styles.rowName}>{c.name}</span>
                <span className={styles.caption}>{categoryCaption(c)}</span>
              </span>
              <span className={styles.moveButtons}>
                <IconButton icon="ChevronUp" label={CATEGORIES.moveUp(c.name)} data-move={`${id}:up`} disabled={i === 0} onClick={() => move(id, -1)} />
                <IconButton icon="ChevronDown" label={CATEGORIES.moveDown(c.name)} data-move={`${id}:down`} disabled={i === order.length - 1} onClick={() => move(id, 1)} />
              </span>
            </li>
          );
        })}
      </ListCard>
    </div>
  );
}

// ---------- New / Edit dialogs ----------

function NewCategoryDialog({
  open,
  onClose,
  all,
  writer,
  onCreated,
  onUseExisting,
}: {
  open: boolean;
  onClose: () => void;
  all: readonly Category[];
  writer: CategoryWriter;
  onCreated: (c: Category) => void;
  onUseExisting: (existing: { id: string; name: string }) => void;
}) {
  const [form, setForm] = useState<CategoryFormState>(EMPTY_FORM);
  const [saving, setSaving] = useState(false);
  const toast = useToast();
  const close = () => {
    setForm(EMPTY_FORM);
    onClose();
  };
  const submit = async () => {
    if (saving) return;
    const { form: checked, input } = validateForm(form);
    setForm(checked);
    if (!input) return;
    setSaving(true);
    const r = await writer.create(input);
    setSaving(false);
    if (r.ok) {
      setForm(EMPTY_FORM);
      onCreated(r.value);
      return;
    }
    const next = afterSaveError(checked, r.error, all);
    if (next) setForm(next);
    else toast.show({ message: r.error.message });
  };
  return (
    <Sheet
      open={open}
      onOpenChange={(o) => (o ? undefined : close())}
      title={CATEGORIES.newCategory}
      footer={
        <Button type="submit" form="new-category" variant="primary" fullWidth loading={saving} loadingText={CATEGORIES.creating} disabled={!!form.nameError}>
          {CATEGORIES.create}
        </Button>
      }
    >
      <form
        id="new-category"
        noValidate
        onSubmit={(e) => {
          e.preventDefault();
          void submit();
        }}
      >
        <CategoryFormFields
          form={form}
          onChange={setForm}
          autoFocusName
          onUseExisting={(e) => {
            setForm(EMPTY_FORM);
            onUseExisting(e);
          }}
        />
      </form>
    </Sheet>
  );
}

function EditCategoryDialog({
  category,
  originalName,
  all,
  writer,
  onClose,
  onSaved,
  onArchive,
}: {
  category: Category;
  originalName: string;
  all: readonly Category[];
  writer: CategoryWriter;
  onClose: () => void;
  onSaved: (c: Category) => void;
  onArchive: () => void;
}) {
  const [form, setForm] = useState<CategoryFormState>(() => formFrom(category));
  const [saving, setSaving] = useState(false);
  const toast = useToast();
  const submit = async () => {
    if (saving) return;
    const { form: checked, input } = validateForm(form);
    setForm(checked);
    if (!input) return;
    setSaving(true);
    const r = await writer.update(category.id, input);
    setSaving(false);
    if (r.ok) {
      onSaved(r.value);
      return;
    }
    const next = afterSaveError(checked, r.error, all);
    if (next) setForm({ ...next, existing: null });
    else toast.show({ message: r.error.message });
  };
  return (
    <Sheet
      open
      onOpenChange={(o) => (o ? undefined : onClose())}
      title={CATEGORIES.editTitle}
      subtitle={originalName}
      footer={
        <Button type="submit" form="edit-category" variant="primary" fullWidth loading={saving} loadingText={CATEGORIES.saving} disabled={!!form.nameError}>
          {CATEGORIES.save}
        </Button>
      }
    >
      <form
        id="edit-category"
        noValidate
        className={styles.editForm}
        onSubmit={(e) => {
          e.preventDefault();
          void submit();
        }}
      >
        <CategoryFormFields form={form} onChange={setForm} />
        <hr className={styles.divider} />
        <div className={styles.archive}>
          <div>
            <Button variant="text" icon="Archive" className={styles.pullLeft} onClick={onArchive}>
              {CATEGORIES.archive}
            </Button>
          </div>
          <InfoNote icon="Clock">{CATEGORIES.archiveNote}</InfoNote>
        </div>
      </form>
    </Sheet>
  );
}
