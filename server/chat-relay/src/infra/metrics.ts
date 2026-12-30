import { monitorEventLoopDelay } from "node:perf_hooks";

/**
 * Metrics in the Prometheus text format (GET /metrics), with no dependency: counters, gauges and histograms, each
 * with optional labels. Kept small on purpose: what's measured is what tells when the next scaling step is due (see
 * README "Metrics"). Names start with `relay_`; times are seconds, as Prometheus expects.
 */
export class Metrics {
  private readonly families = new Map<string, Family>();

  counter(name: string, help: string): Counter {
    return this.family(name, () => new Counter(name, help)) as Counter;
  }

  gauge(name: string, help: string): Gauge {
    return this.family(name, () => new Gauge(name, help)) as Gauge;
  }

  /** A gauge read at scrape time, e.g. open sockets. */
  gaugeFn(name: string, help: string, read: () => number | Record<string, number>, label?: string): void {
    this.family(name, () => new GaugeFn(name, help, read, label));
  }

  histogram(name: string, help: string, buckets: number[]): Histogram {
    return this.family(name, () => new Histogram(name, help, buckets)) as Histogram;
  }

  /** The text a Prometheus scrape gets. */
  render(): string {
    return [...this.families.values()].map((f) => f.render()).join("");
  }

  /** The current value of a counter or gauge, for tests: [labels] as rendered, e.g. `trigger="gap"`. */
  value(name: string, labels = ""): number | undefined {
    const line = this.render()
      .split("\n")
      .find((l) => l.startsWith(labels ? `${name}{${labels}} ` : `${name} `));
    return line === undefined ? undefined : Number(line.slice(line.lastIndexOf(" ") + 1));
  }

  /** Same name twice: the first one (so modules can declare what they use without coordinating). */
  private family(name: string, make: () => Family): Family {
    let family = this.families.get(name);
    if (!family) this.families.set(name, (family = make()));
    return family;
  }
}

type Labels = Record<string, string>;

interface Family {
  render(): string;
}

const escape = (v: string) => v.replace(/\\/g, "\\\\").replace(/\n/g, "\\n").replace(/"/g, '\\"');
const labelText = (labels: Labels | undefined, extra?: string) => {
  const parts = Object.entries(labels ?? {}).map(([k, v]) => `${k}="${escape(v)}"`);
  if (extra) parts.push(extra);
  return parts.length ? `{${parts.join(",")}}` : "";
};
const key = (labels?: Labels) => JSON.stringify(Object.entries(labels ?? {}).sort());
const number = (n: number) => (Number.isFinite(n) ? String(n) : n > 0 ? "+Inf" : n < 0 ? "-Inf" : "NaN");
const header = (name: string, help: string, type: string) => `# HELP ${name} ${help}\n# TYPE ${name} ${type}\n`;

export class Counter implements Family {
  private values = new Map<string, { labels?: Labels; value: number }>();
  constructor(private readonly name: string, private readonly help: string) {}

  inc(labels?: Labels, by = 1): void {
    const k = key(labels);
    const entry = this.values.get(k) ?? { labels, value: 0 };
    entry.value += by;
    this.values.set(k, entry);
  }

  render(): string {
    const lines = [...this.values.values()].map((e) => `${this.name}${labelText(e.labels)} ${number(e.value)}\n`);
    return header(this.name, this.help, "counter") + lines.join("");
  }
}

export class Gauge implements Family {
  private values = new Map<string, { labels?: Labels; value: number }>();
  constructor(private readonly name: string, private readonly help: string) {}

  set(value: number, labels?: Labels): void {
    this.values.set(key(labels), { labels, value });
  }

  render(): string {
    const lines = [...this.values.values()].map((e) => `${this.name}${labelText(e.labels)} ${number(e.value)}\n`);
    return header(this.name, this.help, "gauge") + lines.join("");
  }
}

class GaugeFn implements Family {
  constructor(
    private readonly name: string,
    private readonly help: string,
    private readonly read: () => number | Record<string, number>,
    private readonly label?: string
  ) {}

  render(): string {
    let value: number | Record<string, number>;
    try {
      value = this.read();
    } catch {
      return "";
    }
    const lines =
      typeof value === "number"
        ? [`${this.name} ${number(value)}\n`]
        : Object.entries(value).map(([v, n]) => `${this.name}${labelText({ [this.label ?? "label"]: v })} ${number(n)}\n`);
    return header(this.name, this.help, "gauge") + lines.join("");
  }
}

export class Histogram implements Family {
  private series = new Map<string, { labels?: Labels; counts: number[]; sum: number; count: number }>();
  private readonly buckets: number[];

  constructor(private readonly name: string, private readonly help: string, buckets: number[]) {
    this.buckets = [...buckets].sort((a, b) => a - b);
  }

  observe(value: number, labels?: Labels): void {
    const k = key(labels);
    const s = this.series.get(k) ?? { labels, counts: this.buckets.map(() => 0), sum: 0, count: 0 };
    this.buckets.forEach((b, i) => {
      if (value <= b) s.counts[i]++;
    });
    s.sum += value;
    s.count++;
    this.series.set(k, s);
  }

  /** Times [work] in seconds. */
  async time<T>(work: () => Promise<T>, labels?: Labels): Promise<T> {
    const start = process.hrtime.bigint();
    try {
      return await work();
    } finally {
      this.observe(Number(process.hrtime.bigint() - start) / 1e9, labels);
    }
  }

  render(): string {
    const lines: string[] = [];
    for (const s of this.series.values()) {
      this.buckets.forEach((b, i) => lines.push(`${this.name}_bucket${labelText(s.labels, `le="${number(b)}"`)} ${s.counts[i]}\n`));
      lines.push(`${this.name}_bucket${labelText(s.labels, 'le="+Inf"')} ${s.count}\n`);
      lines.push(`${this.name}_sum${labelText(s.labels)} ${number(s.sum)}\n`);
      lines.push(`${this.name}_count${labelText(s.labels)} ${s.count}\n`);
    }
    return header(this.name, this.help, "histogram") + lines.join("");
  }
}

/** Seconds: from 0.5 ms (a quick Redis call) to 1 s (something badly wrong). */
export const LATENCY_BUCKETS = [0.0005, 0.001, 0.0025, 0.005, 0.01, 0.025, 0.05, 0.1, 0.25, 0.5, 1];

/**
 * The process: memory, and how late the event loop runs (everything here shares one thread, so a slow Lua call or a
 * blocking database call shows up as delay for every socket).
 */
export function processMetrics(metrics: Metrics): void {
  const resolutionMs = 20;
  const delay = monitorEventLoopDelay({ resolution: resolutionMs });
  delay.enable();
  // Each sample includes the sampling interval itself: an idle loop reads ~20 ms. Taken off, an idle loop reads ~0.
  const late = (ns: number) => Math.max(0, ns / 1e9 - resolutionMs / 1_000);
  metrics.gaugeFn("relay_event_loop_delay_seconds", "How late the event loop ran since the last scrape, by percentile.", () => {
    const values = { p50: late(delay.percentile(50)), p99: late(delay.percentile(99)), max: late(delay.max) };
    delay.reset();
    return values;
  }, "quantile");
  metrics.gaugeFn("relay_process_resident_memory_bytes", "Resident memory of this process.", () => process.memoryUsage().rss);
}
