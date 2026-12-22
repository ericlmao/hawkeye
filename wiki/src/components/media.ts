import type { ImageMetadata } from 'astro';

const stills = import.meta.glob<{ default: ImageMetadata }>('../assets/media/*.webp', { eager: true });

/** The still `src/assets/media/<name>.webp`; a name without a file fails the build. */
export function still(name: string): ImageMetadata {
  const file = stills[`../assets/media/${name}.webp`];
  if (!file) throw new Error(`No capture src/assets/media/${name}.webp`);
  return file.default;
}
