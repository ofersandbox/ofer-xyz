import { defineCollection } from 'astro:content';
import { glob } from 'astro/loaders';
import { z } from 'astro/zod';
import { CATEGORIES } from './config';

const categorySlugs = CATEGORIES.map((c) => c.slug) as [string, ...string[]];

const pieces = defineCollection({
  loader: glob({ pattern: '**/*.md', base: './src/content/pieces' }),
  schema: ({ image }) =>
    z.object({
      title: z.string(),
      // Optional ID of your choosing. Shown on the piece page (not the thumbnails)
      // and added to the Stripe product name, so it's on receipts and payments.
      itemId: z.coerce.string().trim().max(40).optional(),
      date: z.coerce.date(),
      category: z.enum(categorySlugs),
      // available  – for sale (Buy button appears once the Stripe link exists)
      // sold       – set automatically by the Stripe sync job, or by hand
      // not-for-sale – portfolio only
      status: z.enum(['available', 'sold', 'not-for-sale']).default('available'),
      price: z.number().positive().optional(), // USD, e.g. 48
      shipping: z.enum(['small', 'medium', 'large']).default('medium'),
      images: z.array(image()).min(1),
      // Size in inches and weight in ounces; the piece page joins the ones given
      // into one line, e.g. Height: 7", Width: 4.5", Mouth: 3.5", Weight: 14 oz
      height: z.number().positive().optional(),
      width: z.number().positive().optional(),
      mouth: z.number().positive().optional(),
      weight: z.number().positive().optional(),
      clay: z.string().optional(),
      glaze: z.string().optional(),
      care: z.string().optional(),
      // ↓ Managed by scripts/stripe-sync.mjs – don't edit by hand.
      stripeLink: z.string().url().optional(),
      stripeLinkId: z.string().optional(),
      stripePriceCents: z.number().int().optional(),
      stripeName: z.string().optional(),
      soldDate: z.coerce.date().optional(),
      soldShowUntil: z.coerce.date().optional(), // sold piece stays in the shop until this day
    }),
});

export const collections = { pieces };
