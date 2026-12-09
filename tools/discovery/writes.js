// Prints non-GET /api/ requests in a bundle's scenario records: method, path, status, body KEYS only (never values).
const b = JSON.parse(require('fs').readFileSync(process.argv[2], 'utf8'));
const shape = (v, d = 0) => v === null ? 'null' : Array.isArray(v) ? '[' + (v.length ? shape(v[0], d + 1) : '') + ']'
  : typeof v === 'object' ? (d > 2 ? '{…}' : '{' + Object.keys(v).map(k => k + ':' + shape(v[k], d + 1)).join(',') + '}') : typeof v;
for (const r of b.records) {
  const it = r.normalized_result?.events?.items; if (!it) continue;
  for (const e of it) {
    if (e.kind !== 'request' || e.method === 'GET' || !/\/api\//.test(e.url.url) || /analytics/.test(e.url.url)) continue;
    const res = it.find(x => x.kind === 'response' && x.transaction_id === e.transaction_id);
    const c = it.find(x => x.kind === 'network-content' && x.transaction_id === e.transaction_id && x.phase === 'request');
    let s = ''; try { s = shape(JSON.parse(Buffer.from(c.body.content, 'base64').toString())); } catch { }
    console.log(r.evidence_id.slice(0, 11), e.method, res?.status, new URL(e.url.url).pathname.replace(/[0-9a-f-]{36}/g, '{id}'), s.slice(0, 400));
  }
}
