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

A page is one `.mdx` file in `src/content/docs/`; its path is its address. Add a new page to `sidebar` in
`astro.config.mjs`, or it has no menu entry.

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
- `npm run check` fails on a link, anchor or image that does not exist.

### Commands and configuration

Put commands a reader can type in an `mc` block. It colours the parameters, and the copy button copies the whole block,
so use one block per command unless they belong together.

````md
```mc
/he lookup u:Alex t:2h a:-block
```
````

Use `yaml` blocks with `title="plugins/Hawkeye/config.yml"` for configuration.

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

The label disappears on its own when `latestRelease` in `src/site.mjs` moves on.

## Writing

Write for the person who has to fix something on a live server. Say what a command does, then what it leaves alone. Take
names, defaults and limits from the source, never from memory.
