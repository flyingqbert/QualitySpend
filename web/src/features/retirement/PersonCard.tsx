"use client";

import { useId } from "react";
import type { RetirementBalanceCaption } from "@/display/retirementBalance";
import { partShares, type RetirementLane, type RetirementPartDisplay, type RetirementPartKind, type RetirementPersonCardDisplay, type RetirementTogetherDisplay } from "@/display/retirement";
import { Card, ConnectionStatusText, Icon, IconButton, PeekAnnouncement, PeekButton, useSize } from "@/ui";
import { personColor, PersonSwatch } from "./PersonSwatch";
import { RETIREMENT_WORDS as W } from "./strings";
import styles from "./Retirement.module.css";

/**
 * One person (Android `PersonCard`): name, age and their settings; the balance (one click opens the balance editor);
 * the display-only timeline; the phases in words; what they'll have when withdrawals start, and where it comes from.
 */
export function PersonCard({
  position,
  card,
  lane,
  onSettings,
  onBalance,
  peek,
  balanceSpoken,
  caption = null,
  balanceDescription,
}: {
  position: number;
  card: RetirementPersonCardDisplay;
  lane: RetirementLane;
  onSettings: () => void;
  onBalance: () => void;
  /** Hide balances: the Eye in the header, left of Settings. */
  peek?: Peek;
  /** The balance as read when a peek is announced. */
  balanceSpoken: string;
  /** A synced balance: "Synced 3 hours ago · 2 accounts" or "Vanguard needs re-auth" under the label (no amount). */
  caption?: RetirementBalanceCaption | null;
  /** The row's screen-reader sentence when it syncs (else the card's own). */
  balanceDescription?: string;
}) {
  const color = personColor(position);
  const headId = useId();
  return (
    <Card as="section" aria-labelledby={headId} className={styles.personCard}>
      <div className={styles.personHead}>
        <h2 id={headId} className={styles.personName}>
          <PersonSwatch position={position} />
          <span>{card.name}</span>
          <span className={styles.personAge}>{card.age}</span>
        </h2>
        <span className={styles.personActions}>
          {peek ? <PeekButton peeking={peek.peeking} onClick={peek.onToggle} /> : null}
          <IconButton icon="Settings" label={W.settingsLabel(card.name)} onClick={onSettings} />
        </span>
      </div>
      {peek ? <PeekAnnouncement text={peek.peeking ? `${card.name}, ${W.balanceToday} ${balanceSpoken}. ${card.atWithdrawalSpoken}.` : null} /> : null}
      <button type="button" className={styles.balanceRow} aria-label={balanceDescription ?? card.balanceDescription} onClick={onBalance}>
        <span className={styles.balanceLabel}>{W.balanceToday}</span>
        {/* The chevron stays with the amount when large text wraps the row. */}
        <span className={styles.balanceEnd}>
          <span className={`${styles.balanceAmount} num`}>{card.balance}</span>
          <Icon name="ChevronRight" size={18} />
        </span>
        {caption ? (
          <span className={styles.balanceCaption}>
            {caption.isReauth ? <ConnectionStatusText state="needs_reauth" compact label={caption.text} /> : caption.text}
          </span>
        ) : null}
      </button>
      <Timeline lane={lane} color={color} card={card} />
      <p className={styles.caption}>{card.phaseCaption}</p>
      <AtRow label={card.atWithdrawalLabel} amount={card.atWithdrawal} spoken={card.atWithdrawalSpoken} />
      <PartsBar parts={card.parts} color={color} />
      <PartsLegend parts={card.parts} color={color} label={W.whereFrom} />
    </Card>
  );
}

/** A group's Eye: whether it peeks, and its toggle. */
export interface Peek {
  peeking: boolean;
  onToggle: () => void;
}

/** "At withdrawals, Sep 2039 … $2,387,672" (wraps at large text); read as [spoken] (a masked amount says "hidden"). */
export function AtRow({ label, sub, amount, spoken }: { label: string; sub?: string; amount: string; spoken: string }) {
  return (
    <div className={styles.atRow}>
      <span className="visually-hidden">{spoken}</span>
      <span aria-hidden="true" className={styles.atRowVisual}>
      <span>
        <span className={styles.atLabel}>{label}</span>
        {sub ? <span className={styles.atSub}>{sub}</span> : null}
      </span>
      <span className={`${styles.atAmount} num`}>{amount}</span>
      </span>
    </div>
  );
}

/** Together (2 people, read only): today's combined balance, the sum at each start, and where it comes from. */
export function TogetherCard({ together, peek }: { together: RetirementTogetherDisplay; peek?: Peek }) {
  const headId = useId();
  return (
    <Card as="section" aria-labelledby={headId}>
      <div className={peek ? styles.togetherHead : undefined}>
        <h2 id={headId} className={styles.togetherTitle}>
          {W.together}
        </h2>
        {peek ? <PeekButton peeking={peek.peeking} onClick={peek.onToggle} /> : null}
      </div>
      {peek ? <PeekAnnouncement text={peek.peeking ? `${together.balanceTodaySpoken}. ${together.sumAtStartsSpoken}.` : null} /> : null}
      <AtRow label={W.balanceToday} amount={together.balanceToday} spoken={together.balanceTodaySpoken} />
      <AtRow label={W.sumAtStarts} sub={together.starts} amount={together.sumAtStarts} spoken={together.sumAtStartsSpoken} />
      <PartsBar parts={together.parts} color="var(--muted)" />
      <PartsLegend parts={together.parts} color="var(--muted)" label={W.whereFromTogether} />
    </Card>
  );
}

/**
 * Working (solid bar), waiting (dashed line) and drawing (a tapering wedge) on one scale for both people, with "Now",
 * the withdrawal month (bold, when it fits) and the end month under it. The caption below says the same in words.
 */
function Timeline({ lane, color, card }: { lane: RetirementLane; color: string; card: RetirementPersonCardDisplay }) {
  const { ref, probeRef, width, rem } = useSize(320);
  const pad = 8;
  const y = 12;
  const span = Math.max(1, width - 2 * pad);
  const clamp = (f: number) => Math.min(1, Math.max(0, f));
  const x0 = pad;
  const xs = pad + clamp(lane.working) * span;
  const xw = pad + clamp(lane.working + lane.waiting) * span;
  const xe = pad + clamp(lane.working + lane.waiting + lane.drawing) * span;
  // Label widths, roughly (12px text): show the withdrawal month only where it clears "Now" and the end month.
  const charW = (12 / 16) * rem * 0.56;
  const nowW = W.now.length * charW;
  const endW = card.endLabel.length * charW;
  const half = (card.withdrawalLabel.length * charW * 1.06) / 2;
  const showDraw = xw - half > x0 + nowW + 10 && xw + half < xe - endW - 10;
  const endLeft = Math.max(0, xe + 2 - endW);
  return (
    <div className={styles.timeline} ref={ref}>
      <span ref={probeRef} className={styles.remProbe} aria-hidden="true" />
      <svg width={width} height={24} role="img" aria-label={card.timelineDescription} style={{ color }} className={styles.timelineSvg}>
        <line x1={pad} x2={width - pad} y1={y} y2={y} className={styles.laneDots} />
        {xs - x0 > 1 ? <rect x={x0} y={y - 6} width={xs - x0} height={12} rx={6} fill="currentColor" /> : null}
        {xw - xs > 1 ? <line x1={xs} x2={xw} y1={y} y2={y} className={styles.laneWait} /> : null}
        <path d={`M${xw} ${y - 6} L${xe} ${y - 1} L${xe} ${y + 1} L${xw} ${y + 6} Z`} className={styles.laneDraw} />
        <line x1={xw} x2={xw} y1={y - 10} y2={y + 10} className={styles.laneStart} />
        <line x1={xe} x2={xe} y1={y - 7} y2={y + 7} className={styles.laneEnd} />
        {xs > x0 + 1 ? <circle cx={xs} cy={y} r={5} className={styles.laneStop} /> : null}
        <circle cx={x0} cy={y} r={3.5} className={styles.laneNow} />
      </svg>
      <div className={`${styles.laneLabels} num`} aria-hidden="true">
        <span style={{ left: Math.max(0, x0 - 2) }}>{W.now}</span>
        {showDraw ? (
          <span className={styles.laneDrawLabel} style={{ left: xw - half }}>
            {card.withdrawalLabel}
          </span>
        ) : null}
        <span style={{ left: endLeft }}>{card.endLabel}</span>
      </div>
    </div>
  );
}

const PART_OPACITY: Record<RetirementPartKind, number> = { today: 1, added: 0.5, growth: 0.16 };

/** Today (solid), Added (half tone), Growth (hatched), with 2px gaps. Decorative: the legend says it in words. */
function PartsBar({ parts, color }: { parts: readonly RetirementPartDisplay[]; color: string }) {
  const { ref, width } = useSize(320);
  const hatch = useId();
  const shares = partShares(parts);
  const gap = 2;
  const avail = Math.max(1, width - gap * Math.max(0, shares.length - 1));
  let x = 0;
  return (
    <div ref={ref} className={styles.partsBar}>
      <svg width={width} height={14} aria-hidden="true" style={{ color }}>
        <defs>
          <pattern id={hatch} width="7" height="7" patternUnits="userSpaceOnUse" patternTransform="rotate(45)">
            <line x1="0" y1="0" x2="0" y2="7" stroke="currentColor" strokeWidth="2" />
          </pattern>
          <clipPath id={`${hatch}-clip`}>
            <rect width={width} height={14} rx={4} />
          </clipPath>
        </defs>
        <g clipPath={`url(#${hatch}-clip)`}>
          {shares.map((p) => {
            const w = Math.max(1, p.share * avail);
            const at = x;
            x += w + gap;
            return (
              <g key={p.kind}>
                <rect x={at} width={w} height={14} fill="currentColor" fillOpacity={PART_OPACITY[p.kind]} />
                {p.kind === "growth" ? <rect x={at} width={w} height={14} fill={`url(#${hatch})`} /> : null}
              </g>
            );
          })}
        </g>
      </svg>
    </div>
  );
}

function PartSwatch({ kind, color }: { kind: RetirementPartKind; color: string }) {
  const id = useId();
  return (
    <svg width="12" height="12" aria-hidden="true" style={{ color }} className={styles.partSwatch}>
      <defs>
        <pattern id={id} width="7" height="7" patternUnits="userSpaceOnUse" patternTransform="rotate(45)">
          <line x1="0" y1="0" x2="0" y2="7" stroke="currentColor" strokeWidth="2" />
        </pattern>
      </defs>
      <rect width="12" height="12" rx="3" fill="currentColor" fillOpacity={PART_OPACITY[kind]} />
      {kind === "growth" ? <rect width="12" height="12" rx="3" fill={`url(#${id})`} /> : null}
    </svg>
  );
}

/** The legend: label over amount in three columns; one column when the card is narrow (large text). */
function PartsLegend({ parts, color, label }: { parts: readonly RetirementPartDisplay[]; color: string; label: string }) {
  return (
    <ul className={styles.legend} aria-label={label}>
      {parts.map((p) => (
        <li key={p.kind}>
          <PartSwatch kind={p.kind} color={color} />
          <span className="visually-hidden">{p.spoken}</span>
          <span className={styles.legendText} aria-hidden="true">
            <span>{p.label}</span> <strong className="num">{p.text}</strong>
          </span>
        </li>
      ))}
    </ul>
  );
}
