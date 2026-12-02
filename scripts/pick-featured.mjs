// Picks the home page's "piece of the day". Runs in the hourly "Sync shop"
// GitHub Action (after the Stripe sync, so sold pieces are already marked).
// It only changes src/data/featured.json once per day (Maryland time), or when
// today's piece stops being available; that commit redeploys the site.
//
//   npm run featured            pick today's piece (no-op if already picked)
//   npm run featured -- --force pick a new one now
import fs from 'node:fs/promises';
import path from 'node:path';
import YAML from 'yaml';

const PIECES_DIR = 'src/content/pieces';
const OUT = 'src/data/featured.json';
const TZ = 'America/New_York';
const REMEMBER = 30; // don't repeat any of the last N picks while others are left
const FORCE = process.argv.includes('--force');

const today = new Intl.DateTimeFormat('en-CA', { timeZone: TZ, year: 'numeric', month: '2-digit', day: '2-digit' }).format(new Date());

const pieces = [];
for (const f of (await fs.readdir(PIECES_DIR)).filter((f) => f.endsWith('.md'))) {
  const m = (await fs.readFile(path.join(PIECES_DIR, f), 'utf8')).match(/^---\r?\n([\s\S]*?)\r?\n---/);
  if (!m) continue;
  const d = YAML.parse(m[1]) ?? {};
  if (!d.images?.length) continue;
  pieces.push({ id: f.replace(/\.md$/, ''), status: d.status ?? 'available' });
}
const available = pieces.filter((p) => p.status === 'available').map((p) => p.id);
const pool = available.length ? available : pieces.map((p) => p.id); // nothing for sale: show anything

let state = { date: '', piece: '', recent: [] };
try { state = { ...state, ...JSON.parse(await fs.readFile(OUT, 'utf8')) }; } catch { /* first run */ }

if (!FORCE && state.date === today && pool.includes(state.piece)) {
  console.log(`Piece of the day (${today}): ${state.piece} — unchanged.`);
  process.exit(0);
}
if (!pool.length) { console.log('No pieces yet — nothing to feature.'); process.exit(0); }

// Prefer pieces not shown recently; if all were, take the one shown longest ago.
const recent = state.recent.filter((id) => pool.includes(id));
const fresh = pool.filter((id) => !recent.includes(id) && id !== state.piece);
const piece = fresh.length
  ? fresh[Math.floor(Math.random() * fresh.length)]
  : recent.find((id) => id !== state.piece) ?? pool[0];

const next = { date: today, piece, recent: [piece, ...state.recent.filter((id) => id !== piece)].slice(0, REMEMBER) };
await fs.mkdir(path.dirname(OUT), { recursive: true });
await fs.writeFile(OUT, JSON.stringify(next, null, 2) + '\n');
console.log(`Piece of the day (${today}): ${piece}`);
