// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
//
// Sensor-like values: each key is a mean-reverting random walk rounded to a sensor's resolution, so consecutive
// readings are close to each other (what real sensors send, and what TimescaleDB compresses). `--values random`
// gives uniform noise instead, the worst case for compression.

/** Small seeded PRNG (mulberry32), so a device's series is repeatable. */
export function prng(seed) {
  let a = seed >>> 0;
  return () => {
    a = (a + 0x6d2b79f5) >>> 0;
    let t = a;
    t = Math.imul(t ^ (t >>> 15), t | 1);
    t ^= t + Math.imul(t ^ (t >>> 7), t | 61);
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

// name, mean, spread, step, decimals
const BASE_KEYS = [
  ['temperature', 22, 6, 0.15, 1],
  ['humidity', 45, 15, 0.4, 1],
  ['pressure', 1013, 8, 0.2, 1],
  ['battery', 3.7, 0.4, 0.004, 2],
  ['co2', 600, 200, 6, 0],
  ['voltage', 230, 6, 0.3, 1],
  ['current', 4, 3, 0.08, 2],
  ['rssi', -70, 12, 1, 0],
];

export function keySpecs(count) {
  const specs = [];
  for (let i = 0; i < count; i++) {
    if (i < BASE_KEYS.length) specs.push(BASE_KEYS[i]);
    else specs.push(['k' + (i + 1), 50, 20, 0.5, 1]);
  }
  return specs;
}

export class DeviceSeries {
  constructor(deviceIndex, keyCount, mode = 'walk') {
    this.rand = prng(0x9e3779b1 ^ (deviceIndex * 2654435761));
    this.specs = keySpecs(keyCount);
    this.mode = mode;
    this.state = this.specs.map(([, mean, spread]) => mean + (this.rand() - 0.5) * spread);
  }

  /** Next reading as a {key: number} object. */
  next() {
    const out = {};
    this.specs.forEach(([name, mean, spread, step, dec], i) => {
      let v;
      if (this.mode === 'random') {
        v = mean + (this.rand() - 0.5) * 2 * spread;
      } else {
        // random step plus a pull back towards the mean
        v = this.state[i] + (this.rand() - 0.5) * 2 * step + (mean - this.state[i]) * 0.01;
        this.state[i] = v;
      }
      const f = 10 ** dec;
      out[name] = Math.round(v * f) / f;
    });
    return out;
  }
}
