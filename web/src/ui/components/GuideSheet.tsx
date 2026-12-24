"use client";

import { useEffect, useRef, useState, type ReactNode } from "react";
import { Icon } from "../icons/Icon";
import { Button } from "./Button";
import { Sheet } from "./Sheet";
import { useLargeText } from "./useSize";
import styles from "./GuideSheet.module.css";

export interface GuidePage {
  title: string;
  text: string;
  /** Muted, under the text. */
  helper: string | null;
  /** Drawn from real components with made-up data; screen readers skip it, as the words say the same. [large]: large text, so stack. */
  picture: (large: boolean) => ReactNode;
}

/** The header's text button on a page before the last (shared `WelcomeSkip`): jumps to [jumpToPage], or with null closes. */
export interface GuideSkip {
  label: string;
  /** Read in place of [label] when they differ ("Skip getting started"); it starts with the visible words. */
  spokenLabel: string;
  jumpToPage: number | null;
}

export interface GuideSheetProps {
  title: string;
  pages: readonly GuidePage[];
  /** Left in any way: ×, Skip that closes, a click outside, Esc, or Got it. */
  onClose: () => void;
  onCloseAutoFocus?: (event: Event) => void;
  /** Getting started: the header's Skip for a page (in place of ×); null on that page shows ×. */
  skip?: (page: number) => GuideSkip | null;
  /** Each page as it opens, the first included (Getting started writes "seen" when its last page opens). */
  onPage?: (page: number) => void;
  /** The ×'s spoken label (default "Close"). */
  closeLabel?: string;
}

const TEXT = { back: "Back", next: "Next", done: "Got it", example: "Example", more: "Scroll for more" } as const;
/** Next does nothing for this long after a page change, so a double click can't skip a page or close the sheet. */
const NEXT_REST_MS = 300;

/**
 * Twin of Android's GuideSheet: a walkthrough of short pages, one at a time (no swipe, so it can't fight the browser's
 * back swipe). Every page is as tall as the tallest, so the buttons don't move; one that still doesn't fit scrolls, with
 * "Scroll for more" until its end. Not in the ui barrel, as only a walkthrough needs it.
 */
export function GuideSheet({ title, pages, onClose, onCloseAutoFocus, skip, onPage, closeLabel }: GuideSheetProps) {
  const [index, setIndex] = useState(0);
  const pageSeen = useRef(onPage);
  pageSeen.current = onPage;
  useEffect(() => pageSeen.current?.(index), [index]);
  const resting = useRef(false);
  const next = useRef<HTMLDivElement>(null);
  const { probeRef, large } = useLargeText();
  const last = index === pages.length - 1;
  const position = `${index + 1} of ${pages.length}`;

  useEffect(() => {
    if (!resting.current) return;
    const timer = window.setTimeout(() => (resting.current = false), NEXT_REST_MS);
    return () => window.clearTimeout(timer);
  }, [index]);

  const go = (to: number) => {
    resting.current = true;
    // Back goes away on the first page.
    if (to === 0) next.current?.querySelector("button")?.focus();
    setIndex(to);
  };
  const onNext = () => {
    if (resting.current) return;
    if (last) onClose();
    else go(index + 1);
  };
  const skipHere = skip?.(index) ?? null;
  const onSkip = () => {
    if (skipHere?.jumpToPage == null) onClose();
    else go(skipHere.jumpToPage);
  };

  return (
    <Sheet
      open
      onOpenChange={(o) => (o ? undefined : onClose())}
      onCloseAutoFocus={onCloseAutoFocus}
      title={title}
      focusTitle
      subtitle={position}
      closeLabel={closeLabel}
      headerAction={
        skipHere ? (
          <Button variant="text" onClick={onSkip} aria-label={skipHere.spokenLabel === skipHere.label ? undefined : skipHere.spokenLabel}>
            {skipHere.label}
          </Button>
        ) : undefined
      }
      footer={
        <div className={styles.buttons}>
          {index > 0 ? (
            <Button size="large" onClick={() => go(index - 1)}>
              {TEXT.back}
            </Button>
          ) : null}
          <div ref={next} key="next" className={styles.next}>
            <Button variant="primary" size="large" fullWidth onClick={onNext}>
              {last ? TEXT.done : TEXT.next}
            </Button>
          </div>
        </div>
      }
    >
      <span ref={probeRef} className={styles.probe} aria-hidden="true" />
      <StepProgress done={index + 1} of={pages.length} />
      <div className={styles.pages}>
        {pages.map((p, i) =>
          i === index ? null : (
            <div key={p.title} className={styles.sizer} aria-hidden="true">
              <Page page={p} large={large} />
            </div>
          ),
        )}
        {/* Read out after Next and Back: "2 of 4. Labels fill in the amount. …" */}
        <div className={styles.current} aria-live="polite" aria-atomic="true">
          <span className="visually-hidden">{`${position}. `}</span>
          <Scroller key={index} label={pages[index]!.title}>
            <Page page={pages[index]!} large={large} />
          </Scroller>
        </div>
      </div>
    </Sheet>
  );
}

/** How far along, drawn: the words ("2 of 4") are the sheet's subtitle. */
function StepProgress({ done, of }: { done: number; of: number }) {
  return (
    <div className={styles.steps} aria-hidden="true">
      {Array.from({ length: of }, (_, i) => (
        <span key={i} className={i < done ? styles.stepDone : styles.step} />
      ))}
    </div>
  );
}

function Page({ page, large }: { page: GuidePage; large: boolean }) {
  const words = (
    <div className={styles.words}>
      <h3 className={styles.title}>{page.title}</h3>
      <p className={styles.text}>{page.text}</p>
      {page.helper ? <p className={styles.helper}>{page.helper}</p> : null}
    </div>
  );
  // At large text the words come first, so a page that scrolls cuts off the picture, never the words.
  return (
    <div className={styles.page}>
      {large ? words : null}
      <div className={styles.picture} aria-hidden="true" inert>
        <span className={styles.tag}>{TEXT.example}</span>
        <div className={styles.drawing}>{page.picture(large)}</div>
      </div>
      {large ? null : words}
    </div>
  );
}

/** The page on show. When it doesn't fit it's a tab stop that scrolls, and says there's more until its end. */
function Scroller({ label, children }: { label: string; children: ReactNode }) {
  const ref = useRef<HTMLDivElement>(null);
  const [more, setMore] = useState<"fits" | "more" | "end">("fits");
  useEffect(() => {
    const el = ref.current;
    if (!el) return;
    const read = () => setMore(el.scrollHeight - el.clientHeight <= 1 ? "fits" : el.scrollHeight - el.scrollTop - el.clientHeight > 1 ? "more" : "end");
    read();
    el.addEventListener("scroll", read, { passive: true });
    const sizes = typeof ResizeObserver === "undefined" ? null : new ResizeObserver(read);
    sizes?.observe(el);
    if (el.firstElementChild) sizes?.observe(el.firstElementChild);
    return () => {
      el.removeEventListener("scroll", read);
      sizes?.disconnect();
    };
  }, []);
  return (
    <>
      <div ref={ref} className={styles.scroller} {...(more === "fits" ? {} : { tabIndex: 0, role: "region", "aria-label": label })}>
        {children}
      </div>
      {more === "fits" ? null : (
        <div className={`${styles.more} ${more === "end" ? styles.atEnd : ""}`} aria-hidden="true">
          <Icon name="ChevronDown" size={16} />
          {TEXT.more}
        </div>
      )}
    </>
  );
}
