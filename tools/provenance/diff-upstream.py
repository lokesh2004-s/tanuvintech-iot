# SPDX-FileCopyrightText: Copyright Tanuvintech
# SPDX-License-Identifier: Apache-2.0
# Tanuvintech code, not derived from ThingsBoard CE.
"""List how a fork directory differs from the pinned upstream tree, as Markdown table rows.

    py -3 tools/provenance/diff-upstream.py <upstream-dir> <fork-dir>

Prints three sections (removed, modified, added). The "reason" of a modified file is taken from its
"Modified by Tanuvintech" comment; JSON files cannot hold comments, so their reason comes from REASONS_NO_COMMENT.
Line-ending-only differences (CRLF vs LF) are ignored.
"""
import os
import re
import sys

SKIP_DIRS = {'.git', 'node_modules', 'target', '.angular', 'dist', '.idea'}
MARK = re.compile(r'Modified by Tanuvintech(?: \d{4})?: (.*?)(?:\s*-->)?\s*$', re.M)
REASONS_NO_COMMENT = [
    (re.compile(r'^src/assets/locale/.*\.json$'), 'Product name and upstream links in translated strings (values only); a stale PE upsell key removed in ar_AE, ca_ES, nl_BE, pl_PL.'),
    (re.compile(r'^src/assets/dashboard/.*\.json$'), 'Upstream documentation and marketing links point at the local /docs placeholder.'),
    (re.compile(r'^src/assets/help/.*\.md$'), 'Product name in help text.'),
    (re.compile(r'^angular\.json$'), 'Upstream favicon removed from the build assets.'),
]


def files(root):
    out = set()
    for dp, dns, fns in os.walk(root):
        dns[:] = [d for d in dns if d not in SKIP_DIRS]
        for f in fns:
            out.add(os.path.relpath(os.path.join(dp, f), root).replace(os.sep, '/'))
    return out


def norm(b):
    return b.replace(b'\r\n', b'\n')


def top_dirs_removed(up, fork, removed):
    """Collapse removed files into the shallowest removed directory where possible."""
    result, seen = [], set()
    for f in sorted(removed):
        parts = f.split('/')
        for i in range(1, len(parts)):
            d = '/'.join(parts[:i])
            if not os.path.exists(os.path.join(fork, d)):
                if d not in seen:
                    seen.add(d)
                    result.append(d + '/')
                break
        else:
            result.append(f)
    return result


def main(up, fork):
    a, b = files(up), files(fork)
    removed = top_dirs_removed(up, fork, a - b)
    modified, added = [], sorted(b - a)
    for f in sorted(a & b):
        x = open(os.path.join(up, f), 'rb').read()
        y = open(os.path.join(fork, f), 'rb').read()
        if norm(x) == norm(y):
            continue
        text = y.decode('utf-8', 'replace')
        m = MARK.search(text)
        reason = m.group(1).strip() if m else next((r for p, r in REASONS_NO_COMMENT if p.match(f)), 'UNDOCUMENTED')
        modified.append((f, reason))
    print('### Removed\n\n| Path |\n|---|')
    for f in removed:
        print(f'| `{f}` |')
    print(f'\n### Modified ({len(modified)})\n\n| File | Reason |\n|---|---|')
    for f, r in modified:
        print(f'| `{f}` | {r} |')
    print(f'\n### Added ({len(added)})\n\n| File |\n|---|')
    for f in added:
        print(f'| `{f}` |')
    return 1 if any(r == 'UNDOCUMENTED' for _, r in modified) else 0


if __name__ == '__main__':
    sys.exit(main(sys.argv[1], sys.argv[2]))
