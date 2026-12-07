# Ofer Ceramics: pottery studio website

Live at <https://ofer-ceramics.studio>. (The repository, Cloudflare Worker and local
folder are still named `ofer-xyz`; that's internal only.)

A fast, static website for one-of-a-kind pottery. **Stripe handles all payments.**
The site has no server, no database and no login that could be attacked, and card
details never touch it.

```
You add a piece (Pages CMS, the Add Piece phone app, or git push)
        │
        ▼
GitHub Action "Sync shop"  ── runs on every push + hourly
  • shrinks photos, strips GPS/EXIF data
  • creates a one-sale-only Stripe payment link for new pieces
  • marks pieces SOLD when Stripe reports a completed checkout
  • turns off links for pieces no longer available
  • commits changes
        │
        ▼
Cloudflare (Workers static assets) rebuilds & deploys ofer-ceramics.studio (free)
```

**Running costs:** $0/month for hosting. Stripe takes about 2.9% + 30¢ per sale.
Stripe Tax adds 0.5% per sale. Your domain is a separate cost.

---

## Everyday use

### Add new pieces (the easy way: Pages CMS)
1. Go to <https://app.pagescms.org>, sign in with GitHub, and open this repository.
2. **Pieces → Add an entry.** Upload photos (the first is the main one), fill in the
   title, price, category, box size and description, then **Save**.
3. Within about 5 minutes the GitHub Action shrinks the photos, creates the Stripe
   "Buy" link, and the site redeploys with the piece for sale.

Before the Buy link exists, the piece shows "Checkout is being set up — ask about it".

### Add pieces from your phone (Android app)
The **Add Piece** app (in `android/`) lets you photograph a pot and publish it in a
minute. Claude looks at the photos and fills in the title, description, category, box
size, glaze and estimated height, width and mouth. You check them, type the price (and
weight, if you've weighed it) and tap **Publish to the shop**. The app saves the piece
to GitHub as *Available*. From there it's the same as a Pages CMS save: the Sync shop
Action shrinks the photos and creates the Stripe Buy link, and the site goes live in
about 5 minutes. Pieces added this way can still be edited in Pages CMS.

**For better measurements**, tap **Take measuring photo** and photograph the pot next to
a tape measure, ruler or credit card. Claude measures against it (it says what it used
and how sure it is). For more accurate sizes add up to 4 measuring photos, for example
one from the side at the pot's level with the tape standing upright (for height) and one
looking down with the tape across the rim (for the opening). Measuring photos are only
sent to Claude; they are never put on the site. The **shop photos** are taken separately, with just the pot. Without a measuring
photo the sizes are rough guesses, so always check them.

**Photos on the phone.** When you publish, the shop photos you took with the app's camera
are also saved, full size, to an **Ofer Ceramics** folder on the phone (photos picked from
the gallery are already there, so they aren't copied). To have them upload to Google
Photos, turn on backup for that folder once: in Google Photos tap **Collections → On this
device → Ofer Ceramics** and switch on **Backup** (the folder appears after the first
publish). To put them in your *Ofer Ceramics* album, select them in Google Photos and tap
**Add to album**. (Google doesn't let apps add to albums you made.)

**One-time setup**
1. *Install the app.* On the phone: *Settings → About phone →* tap *Build number* 7
   times, then *Settings → System → Developer options →* turn on **USB debugging**. Plug
   the phone into the Mac, tap **Allow** on the phone, then run:
   ```bash
   npm run app:install
   ```
   (Or open the `android` folder in Android Studio and press Run.) The app is only on
   your phone, never in the Play Store.
2. *Anthropic API key (for the photo fill-in).* At <https://console.anthropic.com>:
   sign up, add a few dollars of credit under *Billing*, set a monthly spend limit
   under *Limits*, then *API keys → Create key*. Each piece costs roughly 5¢. Without
   a key the app still works; you just type everything yourself.
3. *GitHub token (for publishing).* At <https://github.com/settings/personal-access-tokens/new>:
   choose **Fine-grained token**, expiration 1 year, *Repository access → Only select
   repositories →* `ofer-xyz`, and under *Repository permissions* set **Contents → Read
   and write** (nothing else). Generate it and copy it.
4. Open **Add Piece → Settings** (⚙), paste both keys, then tap **Save & test GitHub**.
   It should say *Connected to ofersandbox/ofer-xyz (main).*

The keys are stored only on the phone, encrypted by Android's keystore. They are never
in this repository. If the phone is lost, delete the token on GitHub and the key on
console.anthropic.com. When the GitHub token expires, the app will say so: make a new
one and paste it in.

To check a new piece on your Mac before it goes live, keep `npm run live` running. It
pulls each new commit, so the piece appears at <http://localhost:4321> (its Buy button
appears after the Stripe sync, a few minutes later).

### Add pieces with code instead
Copy any file in `src/content/pieces/`, put photos in `src/assets/pieces/`, then
commit and push. Photos straight from your phone are fine, because the Action
resizes them. iPhone HEIC files won't work: set *Settings → Camera → Formats →
Most Compatible* so the phone saves JPEGs.

### When something sells
Nothing to do on the website. Stripe emails you the order with the buyer's address.
Within an hour the piece is marked **Sold**. It stays in the shop with a Sold badge
for 3 days (`soldShownDays` in `stripe.config.json`), then moves to *Past work*. Stripe's link
stops working the moment the piece is paid for, so it can't be sold twice.
(Very rarely, two people already in checkout at the same moment can both pay.
The sync log then warns *possible double sale*, and you refund one of them in
Stripe.)

### Piece of the day
The big photo on the home page changes every day: the hourly *Sync shop* job picks
a random piece that's for sale, avoiding the last 30 picks, just after midnight
(Maryland time). It's stored in `src/data/featured.json`. To pick a new one right
away, run `npm run featured -- --force` and push.

### Sold in person at a market?
Set the piece's status to **Sold** in Pages CMS. The next sync turns off its Stripe link.

### Change a price
Edit the price. The sync turns off the old link and creates a new one.

### Replace every Buy link
Needed after changing the site address, shipping prices or Stripe mode (test → live):
*Actions → Sync shop → Run workflow*, tick **Replace all Buy links**, run.

---

## One-time setup

### 1. Put the code on GitHub
Create a **private** repository named `ofer-xyz` at <https://github.com/new>, then:
```bash
cd ~/Claude/ofer-xyz
git init -b main && git add -A && git commit -m "Initial site"
git remote add origin git@github.com:YOUR-USERNAME/ofer-xyz.git
git push -u origin main
```

### 2. Create your Stripe account (start in test mode)
1. Sign up at <https://dashboard.stripe.com/register>. Turn on two-factor
   authentication right away (*Settings → Personal details*).
2. Stay in **Test mode** (toggle at the top) until everything works.
3. **Stripe Tax** (*More → Tax*): set your head-office address in Maryland and add
   a **Maryland registration**. Maryland charges 6% sales tax on these sales, and
   you'll need a Maryland sales-and-use-tax license, which is free from the
   Comptroller of Maryland.
   Don't want Stripe Tax? Set `"automaticTax": false` in `stripe.config.json`,
   but then you need another way to collect tax. Ask your accountant.
4. Create a **restricted key** (*Developers → API keys → Create restricted key*), named
   `github-sync`, with only these permissions:
   | Resource | Permission |
   |---|---|
   | Products | Write |
   | Prices | Write |
   | Payment Links | Write |
   | Shipping Rates | Write |
   | Checkout Sessions | Read |
   | Tax settings (if shown) | Read |

   Everything else stays **None**. Even if this key leaked, it couldn't move money
   or issue refunds.
5. In GitHub: *repo → Settings → Secrets and variables → Actions → New repository
   secret*, name `STRIPE_SECRET_KEY`, value = the `rk_test_…` key.
6. *Actions tab → Sync shop → Run workflow.* Check that Buy links appear in your
   piece files, then buy something on the site with Stripe's test card
   `4242 4242 4242 4242`. Within an hour (or after another manual run) the piece
   should show as Sold.

### 3. Shipping prices
Edit the amounts in `stripe.config.json` (small, medium and large box). New
links use the new rates.

### 4. Host on Cloudflare (free) – done
The site is a Cloudflare Worker serving static files (`wrangler.jsonc`), connected to
this GitHub repository: every push to `main` rebuilds and redeploys it.
- Settings used: build command `npm run build`, deploy command `npx wrangler deploy`.
- Domain: `ofer-ceramics.studio`, registered with Cloudflare and added under
  *Workers & Pages → ofer-xyz → Settings → Domains & Routes*. Keep **auto-renew** on.
- Fallback address: <https://ofer-xyz.ofer-zajicek.workers.dev>.

Security headers (a strict Content-Security-Policy, HSTS and anti-framing) are set
in `public/_headers`.

### 5. Contact form and mailing list
- **Contact:** the form posts to the site's own tiny Cloudflare Worker
  (`worker/index.js`), which emails each message to you through Cloudflare Email
  Routing. No third-party form service sees your messages. The inbox is set in
  `wrangler.jsonc` (`destination_address` and `CONTACT_INBOX`, keep them the same); it
  must be a *verified destination address* under Email Routing. Replies go
  straight to the visitor.
  Spam protection: hidden trap field, same-site check, 5 posts/minute per visitor.
  To test locally: run
  `npm run build && npx wrangler dev`; emails are saved as files instead of sent.
- **Mailing list (currently off):** sign up at <https://buttondown.com> (free up to
  100 subscribers), put your username in `BUTTONDOWN_USERNAME` in `src/config.ts`, and
  add `https://buttondown.com` to `form-action` in `public/_headers`. The sign-up box
  then appears on the home page and in every page's footer.

### 6. Go live
1. In Stripe, switch to **Live mode**, finish account activation (bank account and
   identity), and repeat the Stripe Tax and restricted-key steps there.
2. Replace the GitHub secret with the `rk_live_…` key.
3. Replace the test links with live ones: *Actions → Sync shop → Run workflow*,
   tick **Replace all Buy links**, and run it.
4. Turn off the "work in progress" note: set `SHOP_OPEN = true` in `src/config.ts`.

---

## Working on the site locally

Node 22 is installed in `~/.local/node`. Add it to your PATH once:
```bash
echo 'export PATH="$HOME/.local/node/bin:$PATH"' >> ~/.zshrc && source ~/.zshrc
```
Then:
```bash
npm install
npm run dev
```
Open <http://localhost:4321>.

| Where | What |
|---|---|
| `src/config.ts` | Site name, email, Instagram, form endpoints, categories |
| `src/pages/about.astro` | Your story ✏️ |
| `src/pages/policies.astro` | Shipping and returns policy ✏️ |
| `src/content/pieces/*.md` | One file per piece |
| `src/assets/pieces/` | Piece photos |
| `src/styles/global.css` | Colors, fonts and look |
| `stripe.config.json` | Shipping prices, tax, sold message |
| `scripts/stripe-sync.mjs` | The Stripe automation |
| `.pages.yml` | Pages CMS dashboard fields |
| `android/` | The Add Piece phone app (Kotlin) |

Adding a category means editing it in `src/config.ts`, `.pages.yml` **and**
`android/app/src/main/java/studio/oferceramics/addpiece/Piece.kt`.

## Security notes
- Payments, card data and buyer addresses live only in Stripe.
- The only secret is a restricted Stripe key stored in GitHub's encrypted secrets.
  Never commit it. `.env` files are git-ignored.
- The phone app's Anthropic key and GitHub token live only on the phone (encrypted).
  The GitHub token can only change this one repository's files.
- Keep two-factor authentication on for GitHub, Stripe, Cloudflare and your domain
  registrar. Those accounts are the real "keys to the shop".
- Photos have their EXIF metadata (including GPS location) removed automatically.
- Sync logs never print buyer details, so they're safe even if the repository is
  ever made public.
