# SPDX-FileCopyrightText: Copyright Tanuvintech
# SPDX-License-Identifier: Apache-2.0
# Helpers shared by the deployment tests (sourced by bash). Run from any directory; needs docker compose v2.

# Git Bash: pwd -W gives C:/... which both bash and docker understand
REPO="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && { pwd -W 2>/dev/null || pwd; })"
SMOKE_DIR="$REPO/deploy/.smoke"
FAILS=0

say()  { printf '\n== %s\n' "$*"; }
ok()   { printf '  ok   %s\n' "$*"; }
bad()  { printf '  FAIL %s\n' "$*"; FAILS=$((FAILS + 1)); }
die()  { printf 'FATAL: %s\n' "$*" >&2; exit 2; }

# check "<description>" <command...>
check() { local d="$1"; shift; if "$@" >/dev/null 2>&1; then ok "$d"; else bad "$d"; fi; }
# expect_eq "<description>" "<expected>" "<actual>"
expect_eq() { if [ "$2" = "$3" ]; then ok "$1 ($3)"; else bad "$1: expected '$2', got '$3'"; fi; }

rand_secret() { head -c 24 /dev/urandom | od -An -tx1 | tr -d ' \n'; }

# wait_until <seconds> <command...>
wait_until() {
  local t="$1"; shift; local i=0
  until "$@" >/dev/null 2>&1; do
    i=$((i + 2)); [ "$i" -ge "$t" ] && return 1; sleep 2
  done
}

# run_job <job id>: runs a policy job now. TimescaleDB's scheduler may be running the same job at that moment, which
# makes the manual call fail ("already compressed"); the next call then succeeds. Needs psql_main.
run_job() {
  local n
  for n in 1 2 3; do
    psql_main "call run_job($1)" && return 0
    echo "  info job $1 failed (attempt $n), retrying"; sleep 5
  done
  return 1
}

# Paths inside these tests are container paths; keep Git Bash on Windows from rewriting them.
export MSYS_NO_PATHCONV=1
