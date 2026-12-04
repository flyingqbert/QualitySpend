/**
 * One-at-a-time writes for a repository (Manage categories, Rules): each write is sent after every earlier one has
 * landed (failed or not), in order, so two quick moves can't reach the server swapped and a rollback can't undo a later
 * write. Once nothing is in flight, [settled] calls `onIdle` (the writer's refetches): a refetch between two writes would
 * flash the older state.
 */
export class SerialWriter {
  private chain: Promise<unknown> = Promise.resolve();
  private pending = 0;

  constructor(private readonly onIdle: () => void) {}

  /** Runs [send] after every earlier write. */
  run<T>(send: () => Promise<T>): Promise<T> {
    this.pending++;
    const next = this.chain.then(send, send).finally(() => this.pending--);
    this.chain = next.catch(() => undefined);
    return next;
  }

  /** Call once a write's result is in the cache: `onIdle` runs if no other write is still in flight. */
  settled(): void {
    if (this.pending === 0) this.onIdle();
  }

  /** Writes sent or waiting. */
  get inFlight(): number {
    return this.pending;
  }
}
