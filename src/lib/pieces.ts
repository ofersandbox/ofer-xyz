import { getCollection, type CollectionEntry } from 'astro:content';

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

export const formatPrice = (usd: number) =>
  new Intl.NumberFormat('en-US', { style: 'currency', currency: 'USD', maximumFractionDigits: usd % 1 ? 2 : 0 }).format(usd);
