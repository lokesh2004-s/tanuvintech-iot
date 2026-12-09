// Usage: node step-panels.js <bundle> <evidence-id-prefix> [stepPrefix]
// Prints the "main" tabpanel/dialog part of each step's accessibility snapshot (URLs redacted).
const b = JSON.parse(require('fs').readFileSync(process.argv[2], 'utf8'));
const pre = process.argv[3] || '', sp = process.argv[4] || '';
const rec = b.records.find(r => r.evidence_id.startsWith(pre) && r.normalized_result?.steps);
if (!rec) { console.error('no scenario record'); process.exit(1); }
for (const s of rec.normalized_result.steps) {
  if (sp && !s.step_id.startsWith(sp)) continue;
  const t = s.artifacts?.accessibility?.value?.text || s.accessibility?.value?.text || '';
  const lines = t.split('\n');
  let i = lines.findIndex(l => /- tabpanel ".*" ?:?$|- tabpanel "/.test(l) && !/All"|Groups"/.test(l));
  const d = lines.findIndex(l => /- dialog/.test(l)); if (d >= 0) i = d;
  const ai = lines.findIndex(l => /Resize the AI Assistant/.test(l));
  const out = lines.slice(i < 0 ? 0 : i, ai < 0 ? undefined : ai).filter(l => !/\/url:|- img/.test(l)).slice(0, 60);
  console.log('### ' + s.step_id); console.log(out.join('\n').replace(/https?:\/\/\S+/g, '<url>'));
}
