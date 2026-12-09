// Prints the accessibility tree (non-ignored nodes with a role/name) from a REA
// inspect_web_page Evidence record inside an exported bundle.
// Usage: node a11y-tree.js <bundle.json> [evidenceIdPrefix] [maxDepth]
const fs = require('fs');
const [bundlePath, idPrefix = '', maxDepthArg = '40'] = process.argv.slice(2);
const maxDepth = Number(maxDepthArg);
const bundle = JSON.parse(fs.readFileSync(bundlePath, 'utf8'));
const records = bundle.records || bundle.evidence || [];
const rec = records.find(
  (r) => r.operation === 'inspect_web_page' && r.evidence_id.startsWith(idPrefix || 'ev_')
);
if (!rec) { console.error('no inspect_web_page record found'); process.exit(1); }
const nodes = rec.normalized_result.accessibility.nodes;
const byParent = new Map();
for (const n of nodes) {
  const k = n.parent_id ?? 'root';
  if (!byParent.has(k)) byParent.set(k, []);
  byParent.get(k).push(n);
}
const SKIP = new Set(['none', 'generic', 'InlineTextBox', 'StaticText', 'LineBreak']);
function walk(id, depth) {
  for (const n of byParent.get(id) || []) {
    const show = !n.ignored && !SKIP.has(n.role) && (n.name || ['navigation', 'main', 'banner', 'list', 'listitem', 'menu', 'tab', 'tablist', 'table'].includes(n.role));
    if (show && depth <= maxDepth) {
      const st = (n.states || []).filter((s) => ['expanded', 'selected', 'disabled'].includes(s.name)).map((s) => `${s.name}=${s.value}`).join(',');
      console.log(`${'  '.repeat(depth)}${n.role}: ${n.name ?? ''}${st ? ' [' + st + ']' : ''}`);
    }
    walk(n.node_id, show ? depth + 1 : depth);
  }
}
walk('root', 0);
