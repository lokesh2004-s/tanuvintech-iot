#!/bin/sh
# SPDX-FileCopyrightText: Copyright Tanuvintech
# SPDX-License-Identifier: Apache-2.0
# Tanuvintech code, not derived from ThingsBoard CE.
#
# Clones the last commit the way Git for Windows does (core.autocrlf=true) and checks that the files the containers
# use still have LF line ends and that every shell script parses (.gitattributes). Run from the repository root:
#   sh tests/deploy/windows-clone.sh
set -eu
repo=$(pwd)
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
git -c core.autocrlf=true clone -q --no-hardlinks "file://$repo" "$tmp/clone"
cd "$tmp/clone"
# the clone proves nothing if it did not convert anything
git ls-files --eol README.md | grep -q 'w/crlf' || { echo "FAIL: core.autocrlf=true had no effect"; exit 1; }

bad=$(git ls-files --eol deploy simulator tests/deploy backend/application/src/main/data '*.sh' '*.sql' '*.psql' '*Dockerfile*' \
  | grep -E 'w/(crlf|mixed)' || true)
if [ -n "$bad" ]; then
  echo "FAIL: CRLF line ends in files used by containers:"
  echo "$bad" | head -20
  exit 1
fi
scripts=$(git ls-files '*.sh')
for f in $scripts; do
  shell=sh
  head -n 1 "$f" | grep -q bash && shell=bash
  command -v $shell > /dev/null || { echo "skipped $f: no $shell"; continue; }
  $shell -n "$f" || { echo "FAIL: $f does not parse"; exit 1; }
done
echo "PASS: $(echo "$scripts" | wc -l) scripts and all container files have LF in a Windows clone"
