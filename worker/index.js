// The site's only server code. Two jobs, both ending in an email to your inbox:
//   • /api/contact         – the Contact form
//   • /api/stripe-webhook  – Stripe tells us a piece sold → "Sold: …" email with
//                            the buyer's shipping address (see handleStripe below)
//
// Everything else on the site is static files served directly by Cloudflare;
// this Worker only ever sees requests to /api/* (see "run_worker_first" in
// wrangler.jsonc).
//
// Safety:
//   • It can only send to one inbox (CONTACT_INBOX / destination_address in
//     wrangler.jsonc), a verified destination in Cloudflare Email Routing —
//     Cloudflare refuses anything else, so it can't be used to mail anyone else.
//   • Input is length-limited and checked; the visitor's email goes in Reply-To
//     only after a strict check (no line breaks, so no header injection).
//   • Only accepts posts from the site's own pages (Origin check), is rate
//     limited per visitor, and drops bots that fill the hidden "_gotcha" field.
//   • Logs never include what visitors typed.
import { EmailMessage } from 'cloudflare:email';

const SITE_ORIGINS = ['https://ofer-ceramics.studio', 'https://www.ofer-ceramics.studio', 'https://ofer-xyz.ofer-zajicek.workers.dev'];
const FROM = 'website@ofer-ceramics.studio'; // any address on the domain; no mailbox needed
const LIMITS = { name: 100, email: 200, subject: 200, message: 5000 };
const EMAIL_RE = /^[^\s@<>()",;:\\[\]]{1,64}@[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?(?:\.[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?)+$/;

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (url.pathname === '/api/stripe-webhook') return handleStripe(request, env);
    if (url.pathname !== '/api/contact') return new Response('Not found', { status: 404, headers: SECURITY_HEADERS });
    if (request.method !== 'POST') return new Response('Method not allowed', { status: 405, headers: { ...SECURITY_HEADERS, Allow: 'POST' } });

    const back = (page) => Response.redirect(new URL(page, url.origin).toString(), 303);
    // Turn a message away: log only the reason code (never what was typed) and
    // show the visitor the "didn't go through" page with that code on it.
    const refuse = (reason) => {
      console.log('contact: refused:', reason);
      return back(`/contact/problem/?r=${reason}`);
    };

    // Same-site posts only. Most browsers say where a post came from in the
    // Origin header; some (privacy settings, extensions, in-app browsers) send
    // none or "null", so then accept the browser's Sec-Fetch-Site or Referer.
    // Local testing (wrangler dev) is allowed on localhost.
    const origin = request.headers.get('Origin');
    const local = url.hostname === 'localhost' || url.hostname === '127.0.0.1';
    const noOrigin = !origin || origin === 'null';
    const referer = request.headers.get('Referer') ?? '';
    const fromSite =
      SITE_ORIGINS.includes(origin) ||
      (noOrigin && (request.headers.get('Sec-Fetch-Site') === 'same-origin' || SITE_ORIGINS.some((o) => referer.startsWith(o + '/'))));
    if (!local && !fromSite) {
      if (!noOrigin) {
        console.log('contact: refused: other site');
        return new Response('Forbidden', { status: 403, headers: SECURITY_HEADERS });
      }
      return refuse('origin');
    }

    // A few messages per minute per visitor is plenty for a person.
    if (env.CONTACT_LIMITER) {
      const ip = request.headers.get('CF-Connecting-IP') ?? 'unknown';
      const { success } = await env.CONTACT_LIMITER.limit({ key: ip });
      if (!success) return refuse('busy');
    }

    const type = request.headers.get('Content-Type') ?? '';
    if (!/^(application\/x-www-form-urlencoded|multipart\/form-data)/i.test(type)) return refuse('type');
    if (Number(request.headers.get('Content-Length') ?? 0) > 20000) return refuse('size');

    let form;
    try { form = await request.formData(); } catch { return refuse('form'); }
    const field = (k) => String(form.get(k) ?? '').trim();

    // Honeypot: people never see this field. Pretend it worked so bots move on.
    if (field('_gotcha')) return back('/contact/sent/');

    const name = oneLine(field('name'));
    const email = field('email');
    const subject = oneLine(field('subject'));
    const message = field('message');
    if (!name || name.length > LIMITS.name) return refuse('name');
    if (email.length > LIMITS.email || !EMAIL_RE.test(email)) return refuse('email');
    if (subject.length > LIMITS.subject) return refuse('subject');
    if (!message || message.length > LIMITS.message) return refuse('message');

    if (!env.CONTACT_INBOX || !env.CONTACT_EMAIL) {
      console.error('contact: CONTACT_INBOX variable or CONTACT_EMAIL binding missing');
      return back('/contact/problem/?r=server');
    }

    const raw = mime({
      from: `"Ofer Ceramics website" <${FROM}>`,
      to: env.CONTACT_INBOX,
      replyTo: email,
      subject: `Website message: ${subject || 'from ' + name}`.slice(0, 250),
      text: `Name: ${name}\nEmail: ${email}\nAbout: ${subject || '—'}\n\n${message}\n\n—\nSent from the contact form on ofer-ceramics.studio. Reply to this email to answer ${name}.\n`,
    });
    try {
      await env.CONTACT_EMAIL.send(new EmailMessage(FROM, env.CONTACT_INBOX, raw));
    } catch (e) {
      console.error('contact: send failed:', e?.message ?? e);
      return back('/contact/problem/?r=server');
    }
    console.log('contact: message sent');
    return back('/contact/sent/');
  },
};

const SECURITY_HEADERS = { 'Content-Type': 'text/plain; charset=utf-8', 'X-Content-Type-Options': 'nosniff', 'Cache-Control': 'no-store' };

/** Collapse line breaks/control characters so text is safe in one-line places. */
const oneLine = (s) => s.replace(/[\u0000-\u001f\u007f]+/g, ' ').replace(/\s+/g, ' ').trim();

const b64 = (s) => {
  const bytes = new TextEncoder().encode(s);
  let bin = '';
  for (const b of bytes) bin += String.fromCharCode(b);
  return btoa(bin);
};
const header = (s) => (/^[\x20-\x7e]*$/.test(s) ? s : `=?UTF-8?B?${b64(s)}?=`); // RFC 2047 for non-ASCII

/** Build a plain-text email. All values were checked/one-lined above. */
function mime({ from, to, replyTo, subject, text }) {
  const body = b64(text).replace(/.{1,76}/g, '$&\r\n');
  return [
    `From: ${from}`,
    `To: ${to}`,
    `Reply-To: ${replyTo}`,
    `Subject: ${header(subject)}`,
    `Date: ${new Date().toUTCString()}`,
    `Message-ID: <${crypto.randomUUID()}@ofer-ceramics.studio>`,
    'MIME-Version: 1.0',
    'Content-Type: text/plain; charset=UTF-8',
    'Content-Transfer-Encoding: base64',
    '',
    body,
  ].join('\r\n');
}

// ---------- Sale emails (Stripe webhook) ----------
//
// Stripe calls this when a checkout completes. We check Stripe's signature
// (STRIPE_WEBHOOK_SECRET, a Cloudflare secret) so nobody else can trigger it,
// then email you the sale. Buyer details go only into that email – never logs.
// If the email can't be sent we answer 500, and Stripe retries for days.

const SIGNATURE_TOLERANCE = 300; // seconds

async function handleStripe(request, env) {
  if (request.method !== 'POST') return new Response('Method not allowed', { status: 405, headers: { ...SECURITY_HEADERS, Allow: 'POST' } });
  if (!env.STRIPE_WEBHOOK_SECRET) {
    console.error('stripe: STRIPE_WEBHOOK_SECRET secret missing');
    return new Response('Not configured', { status: 500, headers: SECURITY_HEADERS });
  }
  if (Number(request.headers.get('Content-Length') ?? 0) > 512000) return new Response('Too large', { status: 413, headers: SECURITY_HEADERS });
  const raw = await request.text();
  if (!(await stripeSignatureOk(raw, request.headers.get('Stripe-Signature'), env.STRIPE_WEBHOOK_SECRET))) {
    console.log('stripe: refused: bad signature');
    return new Response('Bad signature', { status: 400, headers: SECURITY_HEADERS });
  }

  let event;
  try { event = JSON.parse(raw); } catch { return new Response('Bad JSON', { status: 400, headers: SECURITY_HEADERS }); }
  const kind = {
    'checkout.session.completed': 'completed',
    'checkout.session.async_payment_succeeded': 'cleared',
    'checkout.session.async_payment_failed': 'failed',
  }[event.type];
  const session = event.data?.object;
  if (!kind || session?.object !== 'checkout.session') {
    return new Response('Ignored', { status: 200, headers: SECURITY_HEADERS }); // other events: nothing to do
  }

  if (!env.CONTACT_INBOX || !env.CONTACT_EMAIL) {
    console.error('stripe: CONTACT_INBOX variable or CONTACT_EMAIL binding missing');
    return new Response('Not configured', { status: 500, headers: SECURITY_HEADERS });
  }
  const sale = saleEmail(session, kind);
  const raw2 = mime({
    from: `"Ofer Ceramics shop" <${FROM}>`,
    to: env.CONTACT_INBOX,
    replyTo: sale.replyTo,
    subject: sale.subject,
    text: sale.text,
  });
  try {
    await env.CONTACT_EMAIL.send(new EmailMessage(FROM, env.CONTACT_INBOX, raw2));
  } catch (e) {
    console.error('stripe: sale email failed:', e?.message ?? e);
    return new Response('Email failed', { status: 500, headers: SECURITY_HEADERS });
  }
  console.log(`stripe: sale email sent (${kind}, ${event.livemode ? 'live' : 'test'})`);
  return new Response('OK', { status: 200, headers: SECURITY_HEADERS });
}

/** Stripe-Signature: "t=<unix>,v1=<hex HMAC-SHA256 of `${t}.${body}`>[,v1=…]". */
async function stripeSignatureOk(body, headerValue, secret) {
  if (!headerValue) return false;
  const parts = headerValue.split(',').map((kv) => kv.split('='));
  const t = parts.find(([k]) => k === 't')?.[1];
  const sigs = parts.filter(([k]) => k === 'v1').map(([, v]) => v);
  if (!t || !/^\d+$/.test(t) || !sigs.length) return false;
  if (Math.abs(Date.now() / 1000 - Number(t)) > SIGNATURE_TOLERANCE) return false; // replayed / stale
  const enc = new TextEncoder();
  const key = await crypto.subtle.importKey('raw', enc.encode(secret), { name: 'HMAC', hash: 'SHA-256' }, false, ['sign']);
  const mac = new Uint8Array(await crypto.subtle.sign('HMAC', key, enc.encode(`${t}.${body}`)));
  const expected = [...mac].map((b) => b.toString(16).padStart(2, '0')).join('');
  return sigs.some((s) => timingSafeEqual(s, expected));
}
const timingSafeEqual = (a, b) => {
  if (a.length !== b.length) return false;
  let diff = 0;
  for (let i = 0; i < a.length; i++) diff |= a.charCodeAt(i) ^ b.charCodeAt(i);
  return diff === 0;
};

/** The "Sold" email: subject, plain text, and the buyer's address for Reply-To. */
function saleEmail(s, kind) {
  const md = s.metadata ?? {};
  const slug = oneLine(String(md.piece ?? '')).slice(0, 120);
  // Links made before titles were stored only have the file name: tidy that up.
  const title = oneLine(String(md.title ?? '')).slice(0, 150) ||
    slug.replace(/^\d{4}-\d\d-\d\d-/, '').replace(/-/g, ' ').replace(/^./, (c) => c.toUpperCase()) || 'A piece';
  const itemId = oneLine(String(md.item_id ?? '')).slice(0, 40);
  const cur = String(s.currency ?? 'usd').toUpperCase();
  const money = (cents) => (typeof cents === 'number' ? new Intl.NumberFormat('en-US', { style: 'currency', currency: cur }).format(cents / 100) : '—');
  const totals = s.total_details ?? {};
  const buyer = s.customer_details ?? {};
  const ship = s.collected_information?.shipping_details ?? s.shipping_details ?? {};
  const addr = ship.address ?? buyer.address ?? {};
  const addressLines = [
    oneLine(String(ship.name ?? buyer.name ?? '')),
    addr.line1, addr.line2,
    [addr.city, [addr.state, addr.postal_code].filter(Boolean).join(' ')].filter(Boolean).join(', '),
    addr.country && addr.country !== 'US' ? addr.country : '',
  ].map((l) => oneLine(String(l ?? ''))).filter(Boolean);
  const email = String(buyer.email ?? '').trim();
  const emailOk = email.length <= 200 && EMAIL_RE.test(email);
  const pi = typeof s.payment_intent === 'string' ? s.payment_intent : s.payment_intent?.id;
  const dash = `https://dashboard.stripe.com/${s.livemode ? '' : 'test/'}${pi ? `payments/${pi}` : `checkout/sessions/${s.id}`}`;
  const name = itemId ? `${title} (ID ${itemId})` : title;
  const pending = kind === 'completed' && s.payment_status !== 'paid'; // bank payments clear later

  const headline = {
    completed: pending ? 'SOLD, but the payment is still clearing (bank payment). Wait for the "Payment cleared" email before shipping.' : 'SOLD. The payment went through, so it is ready to ship.',
    cleared: 'PAYMENT CLEARED. The bank payment for this piece went through: it is ready to ship.',
    failed: 'PAYMENT FAILED. The bank payment for this piece did not go through. Do not ship it. In Pages CMS, set the piece back to Available to sell it again.',
  }[kind];
  const subject = `${{ completed: pending ? 'Sold (payment clearing)' : 'Sold', cleared: 'Payment cleared', failed: 'Payment failed' }[kind]}: ${name}, ${money(s.amount_total)}${s.livemode ? '' : ' [TEST]'}`;
  const text = [
    s.livemode ? null : 'TEST MODE: no real money was paid.',
    s.livemode ? null : '',
    headline,
    '',
    `Piece:     ${title}`,
    itemId ? `ID:        ${itemId}` : null,
    slug ? `Page:      https://ofer-ceramics.studio/piece/${slug}/` : null,
    '',
    `Piece price: ${money(s.amount_subtotal)}`,
    totals.amount_discount ? `Discount:    -${money(totals.amount_discount)}` : null,
    `Shipping:    ${money(totals.amount_shipping)}`,
    `Sales tax:   ${money(totals.amount_tax)}`,
    `Total paid:  ${money(s.amount_total)}`,
    '',
    'Ship to:',
    ...(addressLines.length ? addressLines.map((l) => `  ${l}`) : ['  (no address given – check Stripe)']),
    '',
    `Buyer email: ${emailOk ? email : '(see Stripe)'}`,
    buyer.phone ? `Buyer phone: ${oneLine(String(buyer.phone)).slice(0, 40)}` : null,
    '',
    `In Stripe:   ${dash}`,
    '',
    emailOk ? 'Reply to this email to write to the buyer.' : null,
    'The shop marks the piece Sold on its own within the hour.',
  ].filter((l) => l !== null).join('\n') + '\n';
  return { subject: subject.slice(0, 250), text, replyTo: emailOk ? email : FROM };
}
