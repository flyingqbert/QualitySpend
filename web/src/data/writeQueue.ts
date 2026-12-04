/**
 * Writes serialized per id (PLAN §7): a quick category + Mark reviewed land in the order they were made, and a
 * rollback can't undo a later write. Different ids run in parallel.
 */
export class WriteQueue {
  private tails = new Map<string, Promise<unknown>>();
  private running = 0;

  /** Runs [fn] after every earlier write for [id] has settled (whatever their outcome). */
  run<T>(id: string, fn: () => Promise<T>): Promise<T> {
    const prev = this.tails.get(id) ?? Promise.resolve();
    this.running++;
    const next = prev.then(fn, fn).finally(() => {
      this.running--;
      if (this.tails.get(id) === tail) this.tails.delete(id);
    });
    const tail = next.catch(() => undefined);
    this.tails.set(id, tail);
    return next;
  }

  /**
   * One write that touches every id in [ids] (a bulk change): runs after every earlier write to any of them has settled,
   * and later writes to any of them wait for it.
   */
  runAll<T>(ids: readonly string[], fn: () => Promise<T>): Promise<T> {
    const unique = [...new Set(ids)];
    const prev = Promise.all(unique.map((id) => this.tails.get(id) ?? Promise.resolve()));
    this.running++;
    const next = prev.then(fn, fn).finally(() => {
      this.running--;
      for (const id of unique) if (this.tails.get(id) === tail) this.tails.delete(id);
    });
    const tail = next.catch(() => undefined);
    for (const id of unique) this.tails.set(id, tail);
    return next;
  }

  /** No write is queued or in flight (for any id). */
  get idle(): boolean {
    return this.running === 0;
  }
}
