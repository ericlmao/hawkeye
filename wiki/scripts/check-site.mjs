// Checks the built site (dist/): every link, anchor, picture and video of the site must exist, every picture needs an
// alt text, and no page may lose its place in the menu. Prints each problem and fails if there is one.
import { existsSync, readdirSync, readFileSync } from 'node:fs';
import { join, relative } from 'node:path';
import { base, sections, site } from '../src/site.mjs';

const dist = join(import.meta.dirname, '../dist');
const problems = [];

const pages = readdirSync(dist, { recursive: true })
  .filter(file => file.endsWith('.html'))
  .map(file => {
    const html = readFileSync(join(dist, file), 'utf8');
    const tags = [...html.matchAll(/<([a-z][\w-]*)((?:\s+[^\s=>/]+(?:\s*=\s*(?:"[^"]*"|'[^']*'|[^\s"'>]+))?)*)\s*\/?>/gi)].map(([, name, rest]) => ({
      name: name.toLowerCase(),
      attributes: Object.fromEntries(
        [...rest.matchAll(/([^\s=>/]+)(?:\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'>]+)))?/g)].map(([, key, a, b, c]) => [key.toLowerCase(), decode(a ?? b ?? c ?? '')]),
      ),
    }));
    return { file, address: `${base}/${file.replace(/index\.html$/, '')}`, tags, ids: new Set(tags.map(tag => tag.attributes.id).filter(Boolean)) };
  });
const byAddress = new Map(pages.map(page => [page.address, page]));

function decode(text) {
  return text.replaceAll('&quot;', '"').replaceAll('&#39;', "'").replaceAll('&#38;', '&').replaceAll('&amp;', '&');
}

/** The problem with an address used on a page, or undefined when it leads somewhere (or off the site). */
function fault(page, address) {
  if (/^(data|mailto|javascript):/i.test(address)) return undefined;
  const target = new URL(address, site + page.address);
  if (target.origin !== site) return undefined;
  if (target.pathname !== base && !target.pathname.startsWith(`${base}/`)) return `leaves ${base}/`;
  const file = decodeURIComponent(target.pathname.slice(base.length));
  const linked = byAddress.get(target.pathname);
  if (!linked) {
    if (file.endsWith('/') || !existsSync(join(dist, file))) return 'does not exist';
    return existsSync(join(dist, file, 'index.html')) ? 'needs a / at the end' : undefined;
  }
  const id = decodeURIComponent(target.hash.slice(1));
  return id && !linked.ids.has(id) ? `has no #${id}` : undefined;
}

for (const page of pages) {
  const report = problem => problems.push(`${page.file}: ${problem}`);
  for (const { name, attributes } of page.tags) {
    const addresses = [attributes.href, attributes.src, attributes.poster, ...(attributes.srcset ?? '').split(',').map(part => part.trim().split(/\s+/)[0])];
    // Without a link in between, <link rel="canonical"> and friends of 404.html point at an address that is not a page.
    if (name !== 'link' || attributes.rel !== 'canonical') {
      for (const address of new Set(addresses.filter(Boolean))) {
        const problem = fault(page, address);
        if (problem) report(`<${name}> ${address} ${problem}`);
      }
    }
    if (name === 'img' && attributes.alt === undefined) report(`<img> ${attributes.src} has no alt`);
  }
  const headings = page.tags.filter(tag => tag.name === 'h1').length;
  if (headings !== 1) report(`${headings} <h1>`);
}

const listed = new Set(sections.flatMap(section => section.pages));
const content = join(import.meta.dirname, '../src/content/docs');
for (const file of readdirSync(content, { recursive: true }).filter(name => /\.mdx?$/.test(name))) {
  const id = relative('', file).replace(/\.mdx?$/, '');
  if (id !== '404' && !listed.has(id)) problems.push(`src/content/docs/${file} is not in the menu (src/site.mjs)`);
}

if (problems.length > 0) {
  console.error([...new Set(problems)].join('\n'));
  console.error(`\n${problems.length} problems in ${pages.length} pages`);
  process.exit(1);
}
console.log(`${pages.length} pages: every link, anchor and picture is there`);
