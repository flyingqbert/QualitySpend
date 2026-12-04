"use client";

import { useEffect, useId, useMemo, useRef, useState, type KeyboardEvent } from "react";
import { Icon, type IconName } from "../icons/Icon";
import { Kbd } from "./Kbd";
import { TextField } from "./TextField";
import { useScrollCue } from "./useScrollCue";
import styles from "./CommandMenu.module.css";

export interface CommandItem {
  id: string;
  title: string;
  /** A second line ("Fri, Nov 27 · Dining out"). */
  detail?: string;
  icon?: IconName;
  /** Right-aligned text (an amount). */
  trailing?: string;
  /** A key hint shown at the end (hidden from assistive tech; the help lists it). */
  hint?: string;
  /** The current choice (a theme): a check, and "current" in its name. */
  current?: boolean;
}

export interface CommandGroup {
  id: string;
  title: string;
  items: readonly CommandItem[];
  /** Shown under the group title when it has no items ("Searching…", a load error). */
  status?: string;
}

export interface CommandMenuProps {
  /** The field's accessible name (and the listbox's). */
  label: string;
  placeholder?: string;
  query: string;
  onQueryChange: (query: string) => void;
  groups: readonly CommandGroup[];
  onRun: (item: CommandItem) => void;
  /** When nothing matches ("No matches for “xyz”."). */
  emptyText: string;
  /** For screen readers, after each change ("8 results"). */
  resultsText: string;
}

/**
 * The command palette's body (PLAN §2, P5): a search field that is an ARIA 1.2 combobox over a grouped listbox.
 * Focus stays in the field; ↓/↑ move the active option (`aria-activedescendant`, wrapping), Enter runs it, a click or
 * tap runs any option. The active option is drawn with a tint and an Enter cap, never color alone.
 */
export function CommandMenu({ label, placeholder, query, onQueryChange, groups, onRun, emptyText, resultsText }: CommandMenuProps) {
  const base = useId();
  const listId = `${base}-list`;
  const optionId = (item: CommandItem) => `${base}-o-${item.id}`;
  const flat = useMemo(() => groups.flatMap((g) => g.items), [groups]);
  // The active option; when it's gone (typing, results arriving) or none was picked, the first one.
  const [activeId, setActiveId] = useState<string | null>(null);
  const active = flat.find((i) => i.id === activeId) ?? flat[0] ?? null;
  const showList = flat.length > 0 || groups.some((g) => g.status);

  useEffect(() => {
    if (!active) return;
    document.getElementById(optionId(active))?.scrollIntoView?.({ block: "nearest" });
    // optionId is stable for a given id.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [active?.id]);

  // Results cut by the dialog's end fade out there, so a half-shown group title reads as "more below".
  const list = useRef<HTMLDivElement>(null);
  useScrollCue(list, showList);

  const onKeyDown = (e: KeyboardEvent<HTMLInputElement>) => {
    if (e.nativeEvent.isComposing || e.altKey || e.ctrlKey || e.metaKey) return;
    if (e.key === "ArrowDown" || e.key === "ArrowUp") {
      e.preventDefault();
      if (flat.length === 0) return;
      const i = active ? flat.indexOf(active) : -1;
      const next = e.key === "ArrowDown" ? (i + 1) % flat.length : (i - 1 + flat.length) % flat.length;
      setActiveId(flat[next]!.id);
    } else if (e.key === "Enter") {
      e.preventDefault();
      if (active && !e.repeat) onRun(active);
    }
  };

  return (
    <div className={styles.menu}>
      <TextField
        label={label}
        hideLabel
        type="text"
        role="combobox"
        aria-expanded={showList}
        aria-controls={listId}
        aria-autocomplete="list"
        aria-activedescendant={active ? optionId(active) : undefined}
        autoComplete="off"
        autoCorrect="off"
        autoCapitalize="off"
        spellCheck={false}
        enterKeyHint="go"
        // The dialog opens with the field focused (Radix keeps focus that's already inside it).
        autoFocus
        placeholder={placeholder}
        value={query}
        onValueChange={(q) => {
          // New words: the best match (the first) is active again.
          setActiveId(null);
          onQueryChange(q);
        }}
        onKeyDown={onKeyDown}
        className={styles.field}
      />
      <div ref={list} id={listId} role="listbox" aria-label={label} className={styles.list} hidden={!showList} data-scroll-cue="">
        {groups.map((g) =>
          g.items.length || g.status ? (
            <div key={g.id} role="group" aria-labelledby={`${base}-g-${g.id}`} className={styles.group}>
              <div id={`${base}-g-${g.id}`} role="presentation" className={styles.groupTitle}>
                {g.title}
              </div>
              {g.items.length === 0 && g.status ? (
                <div role="presentation" className={styles.status}>
                  {g.status}
                </div>
              ) : null}
              {g.items.map((item) => {
                const isActive = item.id === active?.id;
                const name = [item.title, item.detail, item.trailing, item.current ? "current" : null].filter(Boolean).join(", ");
                return (
                  <div
                    key={item.id}
                    id={optionId(item)}
                    role="option"
                    aria-selected={isActive}
                    aria-label={name}
                    className={`${styles.option} ${isActive ? styles.active : ""}`}
                    // Keep focus in the field: a pointer press doesn't move it.
                    onMouseDown={(e) => e.preventDefault()}
                    onMouseMove={() => {
                      if (!isActive) setActiveId(item.id);
                    }}
                    onClick={() => onRun(item)}
                  >
                    {item.icon ? <Icon name={item.icon} size={20} className={styles.icon} /> : null}
                    <span className={styles.text}>
                      <span className={styles.title}>{item.title}</span>
                      {item.detail ? <span className={styles.detail}>{item.detail}</span> : null}
                    </span>
                    {item.trailing || item.current || item.hint || isActive ? (
                      <span className={styles.end}>
                        {item.trailing ? <span className={`${styles.trailing} num`}>{item.trailing}</span> : null}
                        {item.current ? <Icon name="Check" size={18} className={styles.check} /> : null}
                        {item.hint ? <Kbd>{item.hint}</Kbd> : null}
                        {isActive ? (
                          <span className={styles.enter}>
                            <Kbd>↵</Kbd>
                          </span>
                        ) : null}
                      </span>
                    ) : null}
                  </div>
                );
              })}
            </div>
          ) : null,
        )}
      </div>
      {showList ? null : <p className={styles.empty}>{emptyText}</p>}
      <p role="status" className="visually-hidden">
        {resultsText}
      </p>
    </div>
  );
}
