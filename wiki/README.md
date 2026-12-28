# Hawkeye wiki

The source of <https://ericlmao.github.io/hawkeye/>. It is an [Astro](https://astro.build) site on
[Starlight](https://starlight.astro.build). `.github/workflows/wiki.yml` builds it on every pull request that touches
`wiki/` and publishes it when the change reaches `main`.

```bash
cd wiki
npm ci
npm run dev       # http://localhost:4321/hawkeye/
npm run check     # build, then check every link, anchor and image of the result
```

## Pages

A page is one `.mdx` file in `src/content/docs/`; its path is its address. Add a new page to `sections` in
`src/site.mjs`, or it has no menu entry and `npm run check` fails.

```mdx
---
title: Lookups
description: Search what happened on your server, by player, time, place, action or item.
---
import Shot from '@components/Shot.astro';
```

- The title is the page's only first-level heading. Start with the content, then use `##` and `###`.
- Link to other pages from the site root, with the closing slash: `[rollbacks](/guide/rollbacks/#preview)`. The build
  adds the `/hawkeye` prefix.
- The search only finds words that stand on a page. If people look for something under another name, use that name once in
  a sentence. The titles of table columns do not count.
- `npm run check` fails on a link, anchor or image that does not exist.

### Tables

Write normal Markdown tables. On a narrow screen each row turns into a block of its own: the first column on top, the
sentence that explains it below, and the other columns with their titles in small print. `src/code/tables.mjs` does this. It
knows the explaining column by its title ("What it does", "Effect" and a few more), and the tables that compare two
things and stay side by side by the title of their first column. Add a new title there.

Put a "not released yet" label into a cell or into the sentence above the table. In the title of a column it disappears on
a phone.

### Commands and configuration

Put commands a reader can type in an `mc` block. It colours the parameters, and the copy button copies the whole block,
so use one block per command unless they belong together. Commands wrap at spaces only, in a block and in a sentence. Every
other language keeps its lines and scrolls inside its frame.

````md
```mc
/he lookup u:Alex t:2h a:-block
```
````

Use `yaml` blocks with `title="plugins/Hawkeye/config.yml"` for configuration. Give every other block with long lines a title
too: the copy button then stands in the title bar and covers no code.

### Pictures and clips

```mdx
<Shot name="inspector" alt="Chat lists three events of the clicked oak planks" caption="Left-click with the inspector on." />
<Clip name="rollback" alt="A blown-up cottage grows back" caption="Slowed down so that you can follow it." />
<Compare before="house-griefed" after="house-restored" alt="A house, burnt and then whole again" />
```

Stills are `src/assets/media/<name>.webp`. Clips are `public/media/<name>.mp4` with the poster
`src/assets/media/<name>-poster.webp`. Every one is a real capture of the plugin on a Paper server;
`docs/knowledge/wiki.md` in the repository says how to take new ones.

### Features newer than the release

The wiki describes `main`. Mark what the latest release does not have yet, at its first mention on a page:

```mdx
Search chat with `text:` <NewerThan release="26.4" />.
```

Readers see the label "not released yet", which leads to an explanation on the Install page. It disappears on its own when
`latestRelease` in `src/site.mjs` moves on. When a command also exists in the release but does something else there, say
so in a sentence.

## Updates

Every release has an update: one `.md` file in `src/content/updates/`, named after the version, such as `26.4.md`. The
[list](https://ericlmao.github.io/hawkeye/updates/), the page of the update and
[`api/updates.json`](https://ericlmao.github.io/hawkeye/api/updates.json) come from it.

```md
---
date: 2026-11-26
description: One sentence for the list, the search and the JSON file.
---

The text, without the title.
```

- Write it for people who decide whether to install the release, and only about what that release has. The tag has to
  exist, because the links to the jar, the release and the changelog are made from the version.
- Raise `latestRelease` in `src/site.mjs` in the same commit. The build fails while the two do not match.
- Use plain Markdown, without components and `:::` notes: the JSON file has the same text.
- Programs read the JSON file. Add fields if you need them, but do not rename or remove one. `src/updates.ts` makes them,
  and `src/content/docs/dev/updates.mdx` describes them.

## Writing

Write for the person who has to fix something on a live server. Say what a command does, then what it leaves alone. Take
names, defaults and limits from the source, never from memory.
