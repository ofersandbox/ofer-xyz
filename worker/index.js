// The site's only server code: receives the Contact form and emails it to you.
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
