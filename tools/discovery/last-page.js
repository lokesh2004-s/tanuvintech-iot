// Prints the page-specific accessibility outline (sidebar removed) of the most
// recent inspect_web_page record in an exported REA bundle.
// Usage: node last-page.js <bundle.json> [maxLines]
const fs = require('fs');
const [file, maxLinesArg = '400'] = process.argv.slice(2);
const b = JSON.parse(fs.readFileSync(file, 'utf8'));
const recs = b.records.filter((r) => r.operation === 'inspect_web_page');
recs.sort((a, c) => (a.normalized_result.capture_window?.ended_at || '').localeCompare(c.normalized_result.capture_window?.ended_at || ''));
const rec = recs[recs.length - 1];
const nodes = rec.normalized_result.accessibility.nodes;
const kids = new Map();
for (const n of nodes) { const k = n.parent_id ?? 'root'; if (!kids.has(k)) kids.set(k, []); kids.get(k).push(n); }
const SKIP = new Set(['none', 'generic', 'InlineTextBox', 'LineBreak']);
const out = [];
function walk(id, d, inNav) {
  for (const n of kids.get(id) || []) {
    const nav = inNav || n.role === 'navigation' && d < 4;
    const show = !n.ignored && !SKIP.has(n.role) && !nav && (n.name || ['dialog', 'tablist', 'table', 'menu', 'form', 'main'].includes(n.role));
    if (show) {
      const st = (n.states || []).filter((s) => ['expanded', 'selected', 'disabled', 'checked', 'required'].includes(s.name) && s.value).map((s) => s.name).join(',');
      out.push(`${'  '.repeat(d)}${n.role}: ${(n.name || '').slice(0, 120)}${st ? ' [' + st + ']' : ''}`);
    }
    walk(n.node_id, show ? d + 1 : d, nav);
  }
}
walk('root', 0, false);
console.log(`# ${rec.normalized_result.target.url}  (${rec.evidence_id})`);
// collapse consecutive duplicate StaticText lines
const dedup = out.filter((l, i) => !(l.includes('StaticText') && out[i - 1] && out[i - 1].endsWith(l.split(': ').slice(1).join(': '))));
console.log(dedup.slice(0, Number(maxLinesArg)).join('\n'));
