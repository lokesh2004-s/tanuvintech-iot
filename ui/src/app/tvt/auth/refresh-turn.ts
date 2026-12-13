// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
// Tanuvintech code, not derived from ThingsBoard CE.
//
// One token refresh at a time across the browser tabs of a user (docs/SECURITY.md section 2 "Rotation").
// Tabs share the token pair in localStorage and the server accepts a refresh token once, so the tabs take turns: the
// first one refreshes, the others use the pair it stored. No Angular imports, so `node --test` can run it.

export interface LocksLike {
  request<T>(name: string, options: { signal?: AbortSignal }, callback: () => Promise<T>): Promise<T>;
}

export interface RefreshTurnDeps<T> {
  /** The stored pair, if it is valid and its refresh token is not `seen`: another tab refreshed meanwhile. */
  newerPair: (seen: string) => T | null;
  /** Sends the refresh token and stores the new pair before it resolves. */
  exchange: (refreshToken: string) => Promise<T>;
  /** navigator.locks. Browsers offer it on https and localhost only. */
  locks?: LocksLike | null;
  lockTimeoutMs?: number;
  /** Without locks: how long a refused tab waits for the pair of the tab that won. */
  waitMs?: number;
  pollMs?: number;
}

const LOCK = 'tvt-token-refresh';

async function turn<T>(seen: string, deps: RefreshTurnDeps<T>, waitMs: number): Promise<T> {
  const newer = deps.newerPair(seen);
  if (newer) {
    return newer;
  }
  try {
    return await deps.exchange(seen);
  } catch (e) {
    const pollMs = deps.pollMs ?? 100;
    if ((e as { status?: number })?.status === 401) {
      for (let waited = 0; waited < waitMs; waited += pollMs) {
        const won = deps.newerPair(seen);
        if (won) {
          return won;
        }
        await new Promise((resolve) => setTimeout(resolve, pollMs));
      }
    }
    throw e;
  }
}

/** Exchanges `seen` (the stored refresh token) for a new pair, or returns the pair another tab got for it. */
export async function refreshInTurn<T>(seen: string, deps: RefreshTurnDeps<T>): Promise<T> {
  const waitMs = deps.waitMs ?? 5000;
  if (!deps.locks) {
    return turn(seen, deps, waitMs);
  }
  const abort = new AbortController();
  const timer = setTimeout(() => abort.abort(), deps.lockTimeoutMs ?? 15000);
  let mine = false;
  try {
    return await deps.locks.request(LOCK, { signal: abort.signal }, () => {
      mine = true;
      clearTimeout(timer);
      return turn(seen, deps, 0);
    });
  } catch (e) {
    if (mine) {
      throw e;
    }
    return turn(seen, deps, waitMs); // the tab that holds the lock hangs
  } finally {
    clearTimeout(timer);
  }
}
