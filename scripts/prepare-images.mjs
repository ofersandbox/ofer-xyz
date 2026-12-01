// Shrinks newly uploaded photos and strips their metadata (EXIF can contain
// the GPS location of your home/studio). Safe to run repeatedly: it only
// rewrites images that are too large or still carry metadata.
//
//   npm run images
import fs from 'node:fs/promises';
import path from 'node:path';
import sharp from 'sharp';

const ROOT = 'src/assets';
const MAX = 2000; // longest edge in px – plenty for zoomed-in detail shots
const EXT = new Set(['.jpg', '.jpeg', '.png', '.webp']);

async function* walk(dir) {
  for (const e of await fs.readdir(dir, { withFileTypes: true })) {
    const p = path.join(dir, e.name);
    if (e.isDirectory()) yield* walk(p);
    else yield p;
  }
}

let changed = 0, problems = 0;
for await (const file of walk(ROOT)) {
  const ext = path.extname(file).toLowerCase();
  if (ext === '.heic' || ext === '.heif') {
    console.error(`✗ ${file}: HEIC isn't supported by browsers. Export as JPEG (on iPhone: Settings → Camera → Formats → Most Compatible).`);
    problems++;
    continue;
  }
  if (!EXT.has(ext)) continue;

  const input = await fs.readFile(file);
  const meta = await sharp(input).metadata();
  const tooBig = Math.max(meta.width ?? 0, meta.height ?? 0) > MAX;
  const hasMeta = Boolean(meta.exif || meta.xmp || meta.iptc || (meta.orientation && meta.orientation !== 1));
  if (!tooBig && !hasMeta) continue;

  let img = sharp(input).rotate(); // apply camera orientation, then drop metadata
  if (tooBig) img = img.resize({ width: MAX, height: MAX, fit: 'inside', withoutEnlargement: true });
  if (ext === '.png') img = img.png({ compressionLevel: 9 });
  else if (ext === '.webp') img = img.webp({ quality: 86 });
  else img = img.jpeg({ quality: 86, mozjpeg: true });
  const out = await img.toBuffer();
  await fs.writeFile(file, out);
  changed++;
  console.log(`✓ ${file}: ${meta.width}×${meta.height}, ${(input.length / 1e6).toFixed(1)}MB → ${(out.length / 1e6).toFixed(1)}MB${hasMeta ? ', metadata removed' : ''}`);
}
console.log(`prepare-images: ${changed} image(s) updated.`);
if (problems) process.exit(1);
