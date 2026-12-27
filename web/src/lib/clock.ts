/**
 * The time of the service, on a computer whose own clock may be wrong.
 *
 * Every answer that says what time it was gives a sample. The answer was made between sending and receiving, so the
 * middle is wrong by at most half of that. The best sample is kept until a better one comes, or until time has made it
 * worse. In between, a clock counts that nobody can set.
 */
export class ServerClock {
  private best: { server: number; local: number; error: number } | null = null;

  constructor(private readonly ticks: () => number) {}

  /** To be called before asking. The result takes the time that the service names. */
  ask(): (time: string) => void {
    const sent = this.ticks();
    return (time) => {
      const received = this.ticks();
      this.add({ server: Date.parse(time), local: (sent + received) / 2, error: (received - sent) / 2 });
    };
  }

  private add(sample: { server: number; local: number; error: number }): void {
    if (Number.isNaN(sample.server)) {
      return;
    }
    const best = this.best;
    if (best) {
      const age = sample.local - best.local;
      const apart = Math.abs(sample.server - (best.server + age));
      // Clocks drift, and some stand still while a computer sleeps. Then the two contradict each other.
      const error = best.error + Math.max(age, 0) * DRIFT;
      if (sample.error > error && apart <= sample.error + error) {
        return;
      }
    }
    this.best = sample;
  }

  /** Milliseconds since 1970, or null before the first sample. */
  now(): number | null {
    return this.best && this.best.server + (this.ticks() - this.best.local);
  }
}

/** A tenth of a second in a minute, far more than real clocks have. */
const DRIFT = 0.1 / 60;

/** Whole seconds until a moment, rounded up so that 0 means that it is over. */
export function secondsUntil(moment: string, now: number): number {
  return Math.max(0, Math.ceil((Date.parse(moment) - now) / 1000));
}

/** 462 becomes 07:42. */
export function clockFace(seconds: number): string {
  const minutes = Math.floor(seconds / 60);
  return `${String(minutes).padStart(2, '0')}:${String(seconds % 60).padStart(2, '0')}`;
}
