import { latestRelease, links, site, url } from '@site';
import { getCollection } from 'astro:content';

/** Every update, the newest first. */
export async function getUpdates() {
  const entries = (await getCollection('updates')).sort((a, b) => b.data.date.getTime() - a.data.date.getTime());
  const newest = entries[0]?.id;
  if (newest !== latestRelease) {
    throw new Error(`The newest update in src/content/updates is ${newest}, but latestRelease in src/site.mjs is ${latestRelease}`);
  }
  return entries.map(entry => ({
    entry,
    version: entry.id,
    title: `Hawkeye ${entry.id}`,
    description: entry.data.description,
    /** Year, month and day, as in the file. */
    date: entry.data.date.toISOString().slice(0, 10),
    day: entry.data.date.toLocaleDateString('en-GB', { dateStyle: 'long', timeZone: 'UTC' }),
    href: url(`/updates/${entry.id}/`),
    release: `${links.source}/releases/tag/${entry.id}`,
    download: `${links.source}/releases/download/${entry.id}/Hawkeye-${entry.id}.jar`,
    changelog: `${links.source}/blob/${entry.id}/CHANGELOG.md`,
    /** The text as Markdown. Its links also work outside this site. */
    markdown: entry.body!.trim().replaceAll('](/', `](${site}${url('/')}`),
  }));
}
