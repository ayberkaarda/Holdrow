import type { Box } from './hall';

/** Pixels for each unit of the hall when seats are close enough to tap. */
export const NEAR = 1.7;
/** Room for the buttons above the seats. */
const HEAD = 62;
/** A finger that moves less than this taps. */
const TAP = 10;

type View = [x: number, y: number, scale: number];

interface Point {
  x: number;
  y: number;
}

/** Where the near map may rest: always seats in view, never empty floor. */
export function bounded([x, y, k]: View, box: Box, width: number, height: number): View {
  const [left, top] = placed({ x: box.x + 113, y: box.y + 124 }, box, width, height, k);
  const [right, bottom] = placed(
    { x: box.x + box.width - 113, y: box.y + box.height - 123 },
    box,
    width,
    height,
    k,
  );
  return [Math.min(left, Math.max(right, x)), Math.min(top, Math.max(bottom, y)), k];
}

/** The view that has a point of the hall in the middle. */
export function placed(point: Point, box: Box, width: number, height: number, k: number): View {
  const head = k === NEAR ? HEAD : 0;
  return [width / 2 - (point.x - box.x) * k, (height + head) / 2 - (point.y - box.y) * k, k];
}

/**
 * One map, two distances: the whole hall, or seats close enough to tap. Zooming moves the same map, so nobody loses
 * their place. While the whole hall rests, the style sheet places it, so it is right before any script runs.
 */
export class Camera {
  private isNear = false;
  private view: View | null = null;
  private speed: View = [0, 0, 0];
  private frameRequest = 0;
  private isGliding = false;
  private isDragged = false;
  private grab: {
    x: number;
    y: number;
    view: View;
    isMoved: boolean;
    log: [number, number, number][];
  } | null = null;
  private readonly fingers = new Map<number, Point>();
  private spread = 0;
  private readonly watch: ResizeObserver;
  private readonly off = new AbortController();
  lens: SVGRectElement | null = null;

  constructor(
    private readonly frame: HTMLElement,
    private readonly layer: HTMLElement,
    private readonly box: Box,
    /** Called when fingers ask for the other distance. */
    private readonly onZoom: (near: boolean, point: Point) => void,
  ) {
    const { signal } = this.off;
    frame.addEventListener('pointerdown', this.down, { signal });
    frame.addEventListener('pointermove', this.move, { signal });
    frame.addEventListener('pointerup', this.up, { signal });
    frame.addEventListener('pointercancel', this.up, { signal });
    frame.addEventListener('click', this.click, { signal, capture: true });
    // Browsers scroll to a button that gets the focus. Here the camera does that.
    frame.addEventListener(
      'scroll',
      () => {
        frame.scrollTo(0, 0);
      },
      { signal },
    );
    this.watch = new ResizeObserver(() => {
      if (this.isNear && this.view && !this.isGliding) {
        this.view = this.bound(this.view);
        this.paint();
      }
    });
    this.watch.observe(frame);
  }

  stop(): void {
    this.off.abort();
    this.watch.disconnect();
    cancelAnimationFrame(this.frameRequest);
    this.rest();
  }

  /** Goes to the seats around a point, or back to the whole hall. */
  go(near: boolean, point: Point): void {
    if (!near && !this.isNear) {
      return;
    }
    this.view ??= this.whole();
    this.isNear = near;
    this.glide(near ? this.bound(this.at(point, NEAR)) : this.whole());
  }

  /** Moves just as far as needed to show a seat. */
  show(point: Point): void {
    if (!this.isNear || !this.view) {
      return;
    }
    const [width, height] = this.size();
    const [x, y, k] = this.view;
    const px = x + (point.x - this.box.x) * k;
    const py = y + (point.y - this.box.y) * k;
    const dx = Math.min(0, width - 40 - px) + Math.max(0, 40 - px);
    const dy = Math.min(0, height - 40 - py) + Math.max(0, HEAD + 40 - py);
    if (dx !== 0 || dy !== 0) {
      this.glide(this.bound([x + dx, y + dy, k]));
    }
  }

  /** The point of the hall under a point of the screen. */
  private under(clientX: number, clientY: number): Point {
    const frame = this.frame.getBoundingClientRect();
    const [x, y, k] = this.view ?? this.whole();
    return {
      x: (clientX - frame.left - x) / k + this.box.x,
      y: (clientY - frame.top - y) / k + this.box.y,
    };
  }

  private size(): [number, number] {
    return [this.frame.clientWidth, this.frame.clientHeight];
  }

  /** The same place as in the style sheet, see .layer. */
  private whole(): View {
    const [width, height] = this.size();
    const { x, y, width: w, height: h } = this.box;
    return placed(
      { x: x + w / 2, y: y + h / 2 },
      this.box,
      width,
      height,
      Math.min((width - 6) / w, height / h),
    );
  }

  private at(point: Point, k: number): View {
    return placed(point, this.box, ...this.size(), k);
  }

  private bound(view: View): View {
    return bounded(view, this.box, ...this.size());
  }

  private rest(): void {
    this.view = null;
    this.speed = [0, 0, 0];
    this.layer.removeAttribute('style');
    delete this.layer.dataset['moving'];
  }

  private paint(): void {
    if (!this.view) {
      return;
    }
    const [x, y, k] = this.view;
    this.layer.dataset['moving'] = '';
    this.layer.style.width = `${this.box.width * NEAR}px`;
    this.layer.style.height = `${this.box.height * NEAR}px`;
    this.layer.style.transform = `translate3d(${x}px, ${y}px, 0) scale(${k / NEAR})`;
    const [width, height] = this.size();
    const lens = { x: this.box.x - x / k, y: this.box.y - y / k, width: width / k, height: height / k };
    for (const [name, value] of Object.entries(lens)) {
      this.lens?.setAttribute(name, value.toFixed(1));
    }
  }

  private readonly down = (e: PointerEvent): void => {
    this.fingers.set(e.pointerId, { x: e.clientX, y: e.clientY });
    this.isDragged = false;
    if (this.fingers.size === 2) {
      this.grab = null;
      this.spread = this.apart();
      return;
    }
    if (!this.isNear || !this.view || !e.isPrimary) {
      return;
    }
    cancelAnimationFrame(this.frameRequest);
    this.isGliding = false;
    this.speed = [0, 0, 0];
    this.grab = {
      x: e.clientX,
      y: e.clientY,
      view: [...this.view],
      isMoved: false,
      log: [[e.timeStamp, e.clientX, e.clientY]],
    };
  };

  private readonly move = (e: PointerEvent): void => {
    if (this.fingers.has(e.pointerId)) {
      this.fingers.set(e.pointerId, { x: e.clientX, y: e.clientY });
    }
    if (this.fingers.size === 2 && this.spread > 0) {
      this.pinch();
      return;
    }
    const grab = this.grab;
    if (!grab || !e.buttons) {
      return;
    }
    const dx = e.clientX - grab.x;
    const dy = e.clientY - grab.y;
    if (!grab.isMoved) {
      if (Math.hypot(dx, dy) < TAP) {
        return;
      }
      grab.isMoved = true;
      this.frame.setPointerCapture(e.pointerId);
    }
    grab.log.push([e.timeStamp, e.clientX, e.clientY]);
    if (grab.log.length > 5) {
      grab.log.shift();
    }
    const [x, y, k] = [grab.view[0] + dx, grab.view[1] + dy, grab.view[2]];
    const [bx, by] = this.bound([x, y, k]);
    // Beyond the edge the map follows less and less.
    const give = (over: number) => (over * 66) / (120 + 0.55 * Math.abs(over));
    this.view = [bx + give(x - bx), by + give(y - by), k];
    this.paint();
  };

  private readonly up = (e: PointerEvent): void => {
    this.fingers.delete(e.pointerId);
    this.spread = 0;
    const grab = this.grab;
    this.grab = null;
    if (!grab?.isMoved || !this.view) {
      return;
    }
    this.isDragged = true;
    const [first, last] = [grab.log[0], grab.log.at(-1)];
    if (first && last) {
      const seconds = Math.max(last[0] - first[0], 1) / 1000;
      this.speed = [(last[1] - first[1]) / seconds, (last[2] - first[2]) / seconds, 0];
    }
    const [x, y, k] = this.view;
    this.glide(this.bound([x + this.speed[0] * 0.099, y + this.speed[1] * 0.099, k]));
  };

  /** Letting go after a drag also is a click on what is under the finger. That was not meant. */
  private readonly click = (e: MouseEvent): void => {
    if (this.isDragged && e.detail > 0) {
      this.isDragged = false;
      e.stopPropagation();
      e.preventDefault();
    } else if (!this.isNear && !(e.target as Element).closest('button')) {
      this.onZoom(true, this.under(e.clientX, e.clientY));
    }
  };

  private apart(): number {
    const [a, b] = [...this.fingers.values()];
    return a && b ? Math.hypot(a.x - b.x, a.y - b.y) : 0;
  }

  private pinch(): void {
    const ratio = this.apart() / this.spread;
    if (this.isNear ? ratio < 0.8 : ratio > 1.2) {
      const [a, b] = [...this.fingers.values()];
      this.spread = 0;
      this.isDragged = true;
      if (a && b) {
        this.onZoom(!this.isNear, this.under((a.x + b.x) / 2, (a.y + b.y) / 2));
      }
    }
  }

  /** A spring without a bounce, so a movement that is interrupted goes on from where it is. */
  private glide(to: View): void {
    cancelAnimationFrame(this.frameRequest);
    const arrive = () => {
      this.isGliding = false;
      this.speed = [0, 0, 0];
      this.view = to;
      if (this.isNear) {
        this.paint();
      } else {
        this.rest();
      }
    };
    if (matchMedia('(prefers-reduced-motion: reduce)').matches) {
      arrive();
      return;
    }
    const stiffness = (2 * Math.PI) / 0.4;
    const tiny = [0.3, 0.3, 0.001] as const;
    let before = performance.now();
    this.isGliding = true;
    const step = (now: number) => {
      const view = this.view;
      if (!view) {
        return;
      }
      const seconds = Math.min(Math.max(now - before, 0) / 1000, 0.032);
      before = now;
      let isThere = true;
      for (const i of [0, 1, 2] as const) {
        const pull = -stiffness * stiffness * (view[i] - to[i]) - 2 * stiffness * this.speed[i];
        this.speed[i] += pull * seconds;
        view[i] += this.speed[i] * seconds;
        isThere &&= Math.abs(view[i] - to[i]) <= tiny[i] && Math.abs(this.speed[i]) <= tiny[i] * 10;
      }
      if (isThere) {
        arrive();
      } else {
        this.paint();
        this.frameRequest = requestAnimationFrame(step);
      }
    };
    this.frameRequest = requestAnimationFrame(step);
  }
}
