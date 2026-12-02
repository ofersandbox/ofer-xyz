// Site-wide settings. Edit these, then rebuild.
export const SITE = {
  name: 'Ofer Ceramics',
  tagline: 'Handmade pottery, one piece at a time',
  description: 'One-of-a-kind, wheel-thrown pottery made in a small Maryland studio.',
  location: 'Maryland, USA',
  email: 'hello@ofer-ceramics.studio', // shown on the contact page – change to your real address
  instagram: '', // e.g. 'https://instagram.com/yourhandle' – leave empty to hide
};

// Contact form: handled by the site's own Cloudflare Worker (worker/index.js),
// which emails each message to the CONTACT_TO secret set in Cloudflare.
export const CONTACT_FORM_ACTION = '/api/contact';

// Mailing list: create a free account at https://buttondown.com and put your username
// here (e.g. 'oferceramics'). While it's empty the sign-up box is hidden everywhere.
// When you turn it on, also add https://buttondown.com to form-action in public/_headers.
export const BUTTONDOWN_USERNAME = '';
export const NEWSLETTER_ON = BUTTONDOWN_USERNAME !== '';

// Piece categories. Keep in sync with the "category" options in .pages.yml.
export const CATEGORIES = [
  { slug: 'mugs-cups', label: 'Mugs & Cups' },
  { slug: 'bowls', label: 'Bowls' },
  { slug: 'plates', label: 'Plates' },
  { slug: 'vases', label: 'Vases' },
  { slug: 'planters', label: 'Planters' },
  { slug: 'other', label: 'Other' },
] as const;

export type CategorySlug = (typeof CATEGORIES)[number]['slug'];
export const categoryLabel = (slug: string) =>
  CATEGORIES.find((c) => c.slug === slug)?.label ?? slug;

export const PAGE_SIZE = 24;

// While false, the home page and shop pages show a "site in progress – purchasing
// isn't available yet" note. Set to true when you go live with Stripe.
export const SHOP_OPEN = false;
