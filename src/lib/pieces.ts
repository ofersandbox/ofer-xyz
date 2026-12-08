import { getCollection, type CollectionEntry } from 'astro:content';
import stripeConfig from '../../stripe.config.json';

export type Piece = CollectionEntry<'pieces'>;

const newestFirst = (a: Piece, b: Piece) => b.data.date.getTime() - a.data.date.getTime();

export async function allPieces() {
  return (await getCollection('pieces')).sort(newestFirst);
}

/** A piece can be bought only when it's available AND its Stripe link exists. */
export const isBuyable = (p: Piece) =>
  p.data.status === 'available' && !!p.data.price && !!p.data.stripeLink;

export async function availablePieces() {
  return (await allPieces()).filter((p) => p.data.status === 'available');
}

/** Sold pieces stay in the shop (marked Sold) until their soldShowUntil day. */
export const isRecentlySold = (p: Piece, now = new Date()) =>
  p.data.status === 'sold' && !!p.data.soldShowUntil && now < p.data.soldShowUntil;

/** What the shop and category pages list: everything for sale plus recent sales. */
export async function shopPieces() {
  return (await allPieces()).filter((p) => p.data.status === 'available' || isRecentlySold(p));
}

export async function soldPieces() {
  return (await allPieces())
    .filter((p) => p.data.status !== 'available')
    .sort((a, b) => (b.data.soldDate ?? b.data.date).getTime() - (a.data.soldDate ?? a.data.date).getTime());
}

// Store-wide sale, set in stripe.config.json ("sale": percent and message).
// The Stripe sync script charges the same discounted price, so they always match.
export const SALE_PERCENT = Math.min(Math.max(Number(stripeConfig.sale?.percent) || 0, 0), 90);
export const SALE_MESSAGE = SALE_PERCENT ? String(stripeConfig.sale?.message ?? `${SALE_PERCENT}% off every piece`) : '';
export const salePrice = (usd: number) => Math.round(usd * (100 - SALE_PERCENT)) / 100;

export const formatPrice = (usd: number) =>
  new Intl.NumberFormat('en-US', { style: 'currency', currency: 'USD', maximumFractionDigits: usd % 1 ? 2 : 0 }).format(usd);

// Units stay on the same line as their numbers (non-breaking spaces).
// Over 16 oz shows as pounds and ounces: 17.3 → "1 lb 1.3 oz", 32 → "2 lbs".
const formatWeight = (oz: number) => {
  if (oz <= 16) return `${oz}\u00a0oz`;
  const lbs = Math.floor(oz / 16);
  const rest = Math.round((oz - lbs * 16) * 10) / 10;
  return `${lbs}\u00a0${lbs === 1 ? 'lb' : 'lbs'}${rest ? ` ${rest}\u00a0oz` : ''}`;
};

// The sizes and weight a piece has, as one line:
// 'Height: 5.5", Mouth: 4", Weight: 1 lb 1.3 oz (490 g)'. Empty if none are set.
export const formatDimensions = (d: Piece['data']) =>
  [
    d.height && `Height: ${d.height}"`,
    d.width && `Width: ${d.width}"`,
    d.mouth && `Mouth: ${d.mouth}"`,
    d.weight && `Weight: ${formatWeight(d.weight)} (${Math.round(d.weight * 28.3495)}\u00a0g)`,
  ].filter(Boolean).join(', ');
