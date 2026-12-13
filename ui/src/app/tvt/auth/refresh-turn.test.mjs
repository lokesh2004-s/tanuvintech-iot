// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
//
// Unit tests for the token refresh across tabs (V4). Run: node --test ui/src/app/tvt/auth/refresh-turn.test.mjs
import test from 'node:test';
import assert from 'node:assert/strict';
import { refreshInTurn } from './refresh-turn.ts';

/** A server that accepts each refresh token once, and the localStorage the tabs share. */
function world({ delayMs = 10 } = {}) {
  const w = { stored: 'r0', used: new Set(), calls: 0, next: 1 };
  w.deps = (extra = {}) => ({
    newerPair: (seen) => w.stored && w.stored !== seen ? { refreshToken: w.stored } : null,
    exchange: async (token) => {
      w.calls++;
      const refused = w.used.has(token);
      w.used.add(token);
      await new Promise((r) => setTimeout(r, refused ? 1 : delayMs));
      if (refused) {
        throw Object.assign(new Error('refused'), { status: 401 });
      }
      w.stored = 'r' + w.next++;
      return { refreshToken: w.stored };
    },
    pollMs: 2, waitMs: 200, ...extra
  });
  return w;
}

/** navigator.locks for one lock name. */
function fakeLocks() {
  let tail = Promise.resolve();
  return {
    request: (name, options, callback) => {
      const run = tail.then(() => callback());
      tail = run.catch(() => undefined);
      return run;
    }
  };
}

test('with locks, three tabs send one refresh and share its pair', async () => {
  const w = world();
  const locks = fakeLocks();
  const pairs = await Promise.all([1, 2, 3].map(() => refreshInTurn('r0', w.deps({ locks }))));
  assert.equal(w.calls, 1);
  assert.deepEqual(pairs.map((p) => p.refreshToken), ['r1', 'r1', 'r1']);
});

test('without locks, a refused tab takes the pair of the tab that won', async () => {
  const w = world({ delayMs: 40 });
  const pairs = await Promise.all([1, 2].map(() => refreshInTurn('r0', w.deps())));
  assert.equal(w.calls, 2);
  assert.deepEqual(pairs.map((p) => p.refreshToken), ['r1', 'r1']);
});

test('a refresh token that is really refused fails', async () => {
  const w = world();
  w.used.add('r0');
  await assert.rejects(refreshInTurn('r0', w.deps({ waitMs: 10 })), /refused/);
  await assert.rejects(refreshInTurn('r0', w.deps({ locks: fakeLocks() })), /refused/);
});

test('other errors are not waited for', async () => {
  const w = world();
  const exchange = async () => { throw Object.assign(new Error('offline'), { status: 0 }); };
  await assert.rejects(refreshInTurn('r0', w.deps({ exchange, waitMs: 60000 })), /offline/);
});

test('a lock that is never released does not block the refresh', async () => {
  const w = world();
  const locks = {
    request: (name, { signal }) => new Promise((_, reject) => signal.addEventListener('abort', () => reject(signal.reason)))
  };
  const pair = await refreshInTurn('r0', w.deps({ locks, lockTimeoutMs: 10 }));
  assert.equal(pair.refreshToken, 'r1');
});
