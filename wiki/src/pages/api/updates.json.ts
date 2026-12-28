import { latestRelease, site } from '@site';
import { getUpdates } from '../../updates';

// Other programs read this. src/content/docs/dev/updates.mdx describes every field: add new ones, but keep these.
export async function GET() {
  const updates = await getUpdates();
  return Response.json({
    latest: latestRelease,
    updates: updates.map(({ version, title, description, date, href, release, download, changelog, markdown }) => ({
      version,
      title,
      description,
      date,
      url: site + href,
      release,
      download,
      changelog,
      markdown,
    })),
  });
}
