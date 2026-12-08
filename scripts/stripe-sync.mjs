// Keeps the site's pieces and Stripe in step. Runs hourly in GitHub Actions
// (.github/workflows/stripe-sync.yml) and whenever you push new pieces.
//
//   1. Marks pieces SOLD when a Stripe checkout for them has completed.
//   2. Turns off the Stripe link of any piece that is no longer available
//      (sold, sold in person, or switched to "not-for-sale"). A sold piece stays
//      in the shop, marked Sold, for `soldShownDays` (stripe.config.json, default 3).
//   0. Gives any piece without an ID the next free number.
//   3. Creates a one-time-only Stripe payment link for every available piece
//      that has a price but no link yet (or whose price or the sale changed).
//
// Usage:
//   STRIPE_SECRET_KEY=rk_test_... npm run stripe:sync              # do it
//   STRIPE_SECRET_KEY=rk_test_... npm run stripe:sync -- --dry-run # just report
//   ... -- --full        check every link's sales history, not just the last 3 days
//   ... -- --reset-links replace every available piece's Buy link (after changing the
//                        site address, shipping prices, or switching test → live)
//
// Never logs buyer names, emails or addresses: GitHub Action logs may be visible.
import fs from 'node:fs/promises';
import path from 'node:path';
import Stripe from 'stripe';
import YAML from 'yaml';

const PIECES_DIR = 'src/content/pieces';
const config = JSON.parse(await fs.readFile('stripe.config.json', 'utf8'));
const args = new Set(process.argv.slice(2));
const DRY = args.has('--dry-run');
const FULL = args.has('--full');
const RESET = args.has('--reset-links');
const LOOKBACK_DAYS = 3;
const SOLD_SHOWN_DAYS = config.soldShownDays ?? 3; // days a sold piece stays in the shop, marked Sold

const key = process.env.STRIPE_SECRET_KEY;
if (!key) {
  console.error('STRIPE_SECRET_KEY is not set. See README → "Connect Stripe".');
  process.exit(1);
}
if (/^sk_live_/.test(key)) {
  console.warn('⚠ Using an unrestricted live secret key. Please create a restricted key (rk_live_…) instead – see README.');
}
const MODE = key.includes('_live_') ? 'LIVE' : 'TEST';
const stripe = new Stripe(key, { maxNetworkRetries: 3, appInfo: { name: 'ofer-xyz-sync' } });
console.log(`Stripe sync — ${MODE} mode, key …${key.slice(-4)}${DRY ? ' (dry run, nothing will change)' : ''}`);

// Fail early, with one clear message, if Stripe Tax isn't ready for this key's account.
if (config.automaticTax) {
  try {
    const tax = await stripe.tax.settings.retrieve();
    console.log(`Stripe Tax status: ${tax.status}`);
    if (tax.status !== 'active') {
      const missing = tax.status_details?.pending?.missing_fields?.join(', ') || 'unknown';
      console.error(`✗ Stripe Tax isn't set up for the account this key belongs to (missing: ${missing}).`);
      console.error('  Open Settings → Tax in the SAME sandbox/account where the key was created.');
      process.exit(1);
    }
  } catch (e) {
    console.log(`Stripe Tax status: couldn't check (${e?.code ?? e?.type ?? 'error'}; give the key "Tax Settings: Read" to see it)`);
  }
}

// ---------- piece files ----------
const FM = /^---\r?\n([\s\S]*?)\r?\n---\r?\n?([\s\S]*)$/;

async function loadPieces() {
  const files = (await fs.readdir(PIECES_DIR)).filter((f) => f.endsWith('.md'));
  const pieces = [];
  for (const f of files) {
    const file = path.join(PIECES_DIR, f);
    const raw = await fs.readFile(file, 'utf8');
    const m = raw.match(FM);
    if (!m) { console.warn(`  skip ${f}: no front matter`); continue; }
    const doc = YAML.parseDocument(m[1]);
    pieces.push({ file, slug: f.replace(/\.md$/, ''), doc, body: m[2], dirty: false });
  }
  return pieces;
}
const get = (p, k) => p.doc.get(k);
const set = (p, k, v) => { p.doc.set(k, v); p.dirty = true; };
const del = (p, k) => { if (p.doc.has(k)) { p.doc.delete(k); p.dirty = true; } };
async function save(p) {
  if (!p.dirty || DRY) return;
  await fs.writeFile(p.file, `---\n${p.doc.toString().trimEnd()}\n---\n${p.body}`);
  p.dirty = false;
}
// What Stripe charges: the piece's price minus any store-wide sale
// ("sale.percent" in stripe.config.json; the site shows the same number).
// Changing the sale changes this, so every Buy link is replaced on the next run.
const SALE_PERCENT = Math.min(Math.max(Number(config.sale?.percent) || 0, 0), 90);
const priceCents = (p) => {
  const v = Number(get(p, 'price'));
  return Number.isFinite(v) && v > 0 ? Math.round(v * (100 - SALE_PERCENT)) : null;
};
const today = (unix) => new Date(unix * 1000).toISOString().slice(0, 10);
const todayStr = new Date().toISOString().slice(0, 10); // UTC, same as the site build
const addDays = (ymd, n) => new Date(Date.parse(`${ymd}T00:00:00Z`) + n * 86400000).toISOString().slice(0, 10);
const ymd = (v) => (v instanceof Date ? v.toISOString() : String(v)).slice(0, 10);

// ---------- shipping rates (created once, reused) ----------
const rateCache = {};
async function shippingRate(tier) {
  if (rateCache[tier]) return rateCache[tier];
  const want = config.shipping[tier] ?? config.shipping.medium;
  const amount = Math.round(want.amount * 100);
  for await (const r of stripe.shippingRates.list({ active: true, limit: 100 })) {
    if (r.metadata?.ofer_tier === tier && r.fixed_amount?.amount === amount && r.display_name === want.label) {
      return (rateCache[tier] = r.id);
    }
  }
  if (DRY) return (rateCache[tier] = `(new ${tier} rate)`);
  const r = await stripe.shippingRates.create({
    display_name: want.label,
    type: 'fixed_amount',
    fixed_amount: { amount, currency: config.currency },
    tax_behavior: 'exclusive',
    delivery_estimate: { minimum: { unit: 'business_day', value: 3 }, maximum: { unit: 'business_day', value: 8 } },
    metadata: { ofer_tier: tier },
  });
  console.log(`  + created shipping rate "${want.label}" ($${want.amount})`);
  return (rateCache[tier] = r.id);
}

async function deactivate(linkId) {
  if (DRY || !linkId) return;
  try {
    await stripe.paymentLinks.update(linkId, { active: false });
  } catch (e) {
    if (e?.code !== 'resource_missing') throw e; // link from the other mode / deleted: nothing to do
  }
}

// ---------- main ----------
const pieces = await loadPieces();

// 0) IDs: a piece with no ID gets the next number after the highest numeric ID
// in use (oldest piece first). IDs you type yourself are never changed.
{
  const idOf = (p) => String(get(p, 'itemId') ?? '').trim();
  let next = Math.max(1000, ...pieces.map(idOf).filter((v) => /^\d+$/.test(v)).map(Number)) + 1;
  const missing = pieces.filter((p) => !idOf(p))
    .sort((a, b) => ymd(get(a, 'date') ?? '').localeCompare(ymd(get(b, 'date') ?? '')) || a.slug.localeCompare(b.slug));
  for (const p of missing) {
    set(p, 'itemId', String(next));
    console.log(`  # ID ${next}: ${p.slug}${DRY ? ' (dry run: not saved)' : ''}`);
    next++;
  }
  if (!DRY) for (const p of missing) await save(p);
}
const byLink = new Map(pieces.filter((p) => get(p, 'stripeLinkId')).map((p) => [get(p, 'stripeLinkId'), p]));
const counts = { sold: 0, deactivated: 0, created: 0, errors: 0 };

// 1) Detect sales
const since = Math.floor(Date.now() / 1000) - LOOKBACK_DAYS * 86400;
const paidPerLink = new Map();
const listParams = { status: 'complete', limit: 100, ...(FULL ? {} : { created: { gte: since } }) };
for await (const s of stripe.checkout.sessions.list(listParams)) {
  const linkId = typeof s.payment_link === 'string' ? s.payment_link : s.payment_link?.id;
  if (!linkId || !byLink.has(linkId)) continue;
  const list = paidPerLink.get(linkId) ?? [];
  list.push(s);
  paidPerLink.set(linkId, list);
}
for (const [linkId, sessions] of paidPerLink) {
  const p = byLink.get(linkId);
  if (sessions.length > 1) {
    console.warn(`⚠ ${p.slug}: ${sessions.length} completed checkouts — possible double sale. Check the Stripe dashboard and refund one buyer.`);
  }
  // Only a sale through the piece's current, live link counts. If the link was
  // already turned off and you set the piece back to Available (e.g. after a
  // test purchase or a refund), the old sale is history: list it again.
  if (get(p, 'status') === 'available' && get(p, 'stripeLink')) {
    set(p, 'status', 'sold');
    const soldOn = today(Math.min(...sessions.map((s) => s.created)));
    set(p, 'soldDate', soldOn);
    if (SOLD_SHOWN_DAYS > 0) set(p, 'soldShowUntil', addDays(soldOn, SOLD_SHOWN_DAYS));
    counts.sold++;
    console.log(`  $ SOLD: ${p.slug}`);
  }
}

for (const p of pieces) {
  try {
    const status = get(p, 'status') ?? 'available';
    const linkId = get(p, 'stripeLinkId');

    // 2) Not for sale any more → make sure the link can't be used
    if (status !== 'available') {
      if (get(p, 'stripeLink')) {
        // Marked Sold by hand (e.g. sold at a market): record the day and keep
        // it in the shop for a few days, like an online sale.
        if (status === 'sold' && !get(p, 'soldDate')) set(p, 'soldDate', todayStr);
        if (status === 'sold' && !get(p, 'soldShowUntil') && SOLD_SHOWN_DAYS > 0) {
          set(p, 'soldShowUntil', addDays(ymd(get(p, 'soldDate')), SOLD_SHOWN_DAYS));
        }
        await deactivate(linkId);
        del(p, 'stripeLink'); // keep stripeLinkId as a record
        counts.deactivated++;
        console.log(`  – link off: ${p.slug} (${status})`);
      }
      // Its days in the shop are over (or it isn't "sold"): the commit this makes
      // rebuilds the site, which moves the piece to Past work.
      const until = get(p, 'soldShowUntil');
      if (until && (status !== 'sold' || ymd(until) <= todayStr)) {
        del(p, 'soldShowUntil');
        console.log(`  · leaves the shop: ${p.slug}`);
      }
      await save(p);
      continue;
    }

    // 3) Available → needs a link matching its current price
    if (!p.doc.has('status')) set(p, 'status', 'available'); // CMS can drop the default
    del(p, 'soldDate'); // back on sale: forget an old sold date
    del(p, 'soldShowUntil');
    const cents = priceCents(p);
    if (!cents) { await save(p); continue; } // no price yet: shows "ask about it"
    // The name buyers see at checkout and on receipts, and you see in Stripe and
    // its payment emails: the title, plus the piece's ID when it has one.
    const title = String(get(p, 'title') ?? p.slug);
    const itemId = String(get(p, 'itemId') ?? '').trim().slice(0, 40);
    const name = itemId ? `${title} (ID ${itemId})` : title;
    // Links made before IDs existed have no stripeName: they were named by title.
    const linkName = get(p, 'stripeName') ?? title;
    const upToDate = get(p, 'stripePriceCents') === cents && linkName === name;
    if (!RESET && linkId && get(p, 'stripeLink') && upToDate) { await save(p); continue; }

    if (linkId) { await deactivate(linkId); console.log(`  – old link off (${RESET ? 'replacing all links' : 'price or ID changed'}): ${p.slug}`); }
    const tier = String(get(p, 'shipping') ?? 'medium');
    if (DRY) {
      console.log(`  + would create link: ${p.slug} ($${cents / 100}, ${tier} shipping)`);
      counts.created++;
      continue;
    }
    const pieceUrl = `${config.siteUrl}/piece/${p.slug}/`;
    const product = await stripe.products.create(
      { name, url: pieceUrl, tax_code: config.taxCode, metadata: { piece: p.slug, item_id: itemId } }
    );
    const price = await stripe.prices.create(
      { product: product.id, unit_amount: cents, currency: config.currency, tax_behavior: 'exclusive' }
    );
    // No idempotency keys here: Stripe replays a saved error for 24h, so a fixed
    // settings problem (e.g. tax address) would keep failing. A rare duplicate
    // link is harmless – only the one written to the piece file is ever shown.
    const link = await stripe.paymentLinks.create(
      {
        line_items: [{ price: price.id, quantity: 1 }],
        restrictions: { completed_sessions: { limit: 1 } }, // one of a kind: sell once
        inactive_message: config.soldMessage,
        shipping_address_collection: { allowed_countries: ['US'] },
        shipping_options: [{ shipping_rate: await shippingRate(tier) }],
        automatic_tax: { enabled: Boolean(config.automaticTax) },
        after_completion: { type: 'redirect', redirect: { url: `${config.siteUrl}/thanks/` } },
        metadata: { piece: p.slug, item_id: itemId, title: title.slice(0, 450) },
        payment_intent_data: { description: `${name} (${p.slug})`, metadata: { piece: p.slug, item_id: itemId } },
      }
    );
    set(p, 'stripeLink', link.url);
    set(p, 'stripeLinkId', link.id);
    set(p, 'stripePriceCents', cents);
    if (itemId) set(p, 'stripeName', name); else del(p, 'stripeName');
    await save(p);
    counts.created++;
    console.log(`  + link created: ${p.slug} ($${cents / 100})`);
  } catch (e) {
    counts.errors++;
    console.error(`✗ ${p.slug}: ${e?.message ?? e}`);
  }
}

// 4) Stray links: any still-active link this script made (it has a "piece" tag)
// that isn't the one a piece file points to – e.g. a duplicate from an
// interrupted run, or a piece that was deleted – is turned off, so the only
// way to buy a piece is the Buy button on its page.
if (!DRY && !counts.errors) {
  const current = new Set(pieces.map((p) => get(p, 'stripeLink') && get(p, 'stripeLinkId')).filter(Boolean));
  for await (const link of stripe.paymentLinks.list({ active: true, limit: 100 })) {
    if (!link.metadata?.piece || current.has(link.id)) continue;
    await deactivate(link.id);
    counts.deactivated++;
    console.log(`  – stray link off: ${link.metadata.piece}`);
  }
}

console.log(`Done: ${counts.sold} sold, ${counts.deactivated} link(s) turned off, ${counts.created} link(s) ${DRY ? 'to create' : 'created'}, ${counts.errors} error(s).`);
if (process.env.GITHUB_STEP_SUMMARY && !DRY) {
  await fs.appendFile(process.env.GITHUB_STEP_SUMMARY,
    `### Stripe sync (${MODE})\n| sold | links off | links created | errors |\n|---|---|---|---|\n| ${counts.sold} | ${counts.deactivated} | ${counts.created} | ${counts.errors} |\n`);
}
if (counts.errors) process.exit(1);
