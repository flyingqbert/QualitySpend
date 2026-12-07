/**
 * Serialized, latest-wins saves of one value per key (a 529 plan per account; design/529-projection/projection.md §7.2),
 * the twin of `:shared` `LatestWinsSaves`.
 *
 * - Optimistic: [save] shows the new value at once.
 * - One save in flight per key; an edit made while one is in flight replaces the single queued save (only the newest is
 *   sent next). Each edit gets a generation number.
 * - The last **confirmed** value (from the last successful response, or what was shown when nothing was pending) is
 *   kept. A failure rolls back to it only when nothing newer is queued or in flight; otherwise the newer save settles
 *   the state and this one reports nothing.
 * - A refresh takes [stamp] before fetching and asks [kept] after: the keys whose on-screen value must stay (a save is
 *   pending, or one showed a value after the fetch started, so the server's copy may be older).
 */
export class LatestWinsSaves<V> {
  private slots = new Map<string, Slot<V>>();
  /** Bumped each time any key shows a value. */
  private version = 0;

  /** Take before fetching; pass to [kept] once the fetched data is in. */
  stamp(): number {
    return this.version;
  }

  /** Keys a refresh fetched after [since] must not overwrite. */
  kept(since: number): Set<string> {
    const keep = new Set<string>();
    for (const [k, s] of this.slots) if (s.pending > 0 || s.touched > since) keep.add(k);
    return keep;
  }

  /** A save for [key] is queued or in flight. */
  pending(key: string): boolean {
    return (this.slots.get(key)?.pending ?? 0) > 0;
  }

  /**
   * Saves [value] for [key]. [shown] is what's on screen now (it becomes the confirmed value when nothing is pending);
   * [show] puts a value on screen; [send] makes the request; [onConfirmed] runs with the server's answer when this save
   * is the newest (so it can replace the optimistic copy).
   *
   * Resolves to the error only when this save failed and was rolled back; a save replaced by a newer one (never sent,
   * or failed with a newer one pending) resolves to null: the newer save reports for both.
   */
  async save<R, E = unknown>(o: {
    key: string;
    value: V;
    shown: V;
    show: (v: V) => void;
    send: (v: V) => Promise<R>;
    confirmedFrom: (r: R) => V;
    onConfirmed: (r: R) => void;
  }): Promise<E | null> {
    let s = this.slots.get(o.key);
    if (!s) {
      s = { confirmed: o.shown, generation: 0, pending: 0, touched: 0, chain: Promise.resolve() };
      this.slots.set(o.key, s);
    }
    const slot = s;
    if (slot.pending === 0) slot.confirmed = o.shown;
    slot.pending++;
    slot.touched = ++this.version;
    o.show(o.value);
    const generation = ++slot.generation;
    const run = slot.chain.then(async (): Promise<Outcome<R>> => {
      if (generation !== slot.generation) return { kind: "skipped" };
      try {
        return { kind: "ok", value: await o.send(o.value) };
      } catch (error) {
        return { kind: "err", error };
      }
    });
    slot.chain = run.then(() => undefined);
    const result = await run;
    slot.pending--;
    const newest = generation === slot.generation;
    if (result.kind === "ok") {
      slot.confirmed = o.confirmedFrom(result.value);
      if (newest) {
        slot.touched = ++this.version;
        o.onConfirmed(result.value);
      }
      return null;
    }
    if (result.kind === "err" && newest) {
      slot.touched = ++this.version;
      o.show(slot.confirmed);
      return result.error as E;
    }
    return null;
  }
}

interface Slot<V> {
  confirmed: V;
  generation: number;
  pending: number;
  /** [LatestWinsSaves.version] when this key last showed a value (an edit, a rollback or a confirmation). */
  touched: number;
  chain: Promise<void>;
}

type Outcome<R> = { kind: "skipped" } | { kind: "ok"; value: R } | { kind: "err"; error: unknown };
