# Wiki Facts

`wiki/` is the source of <https://ericlmao.github.io/hawkeye/>. `wiki/README.md` says how to write a page; this page holds
what the code does not show.

## Site

- Astro with Starlight. Markdown goes through Starlight's own processor (Sätteri), so remark and rehype plugins do not
  run. Four plugins of our own do: two in `astro.config.mjs` put `/hawkeye` in front of links that start with `/` and keep a
  figure and its unit on one line,
  `src/code/tables.mjs` prepares tables for narrow screens, and `src/code/commands.mjs` keeps `a:-block` on one line. A
  container query reads `em` in the font size of its container, which is how one rule in `theme.css` serves every kind of
  table.
- `src/site.mjs` holds the menu, the previous and next links, the page index of the front page and `latestRelease`.
  Raise `latestRelease` with every release, and add the update (`wiki/README.md`, "Updates"); the build fails if only one
  of them moves. The "not released yet" labels of the older release then disappear. Look for
  sentences with "release 26.4" and "next release" at the same time (the front page has two), and rewrite the explanation on
  the Install page.
- `/api/updates.json` is a file like every other, so there are no parameters. GitHub Pages sends
  `access-control-allow-origin: *`, so scripts of other sites can read it (checked 2026-12-28).
- Pre-releases get no update, and `latest` in the JSON file is always the newest stable release.
- A page of our own (`src/pages/`) goes through `StarlightPage`. It is not in the menu, and Starlight only puts links at the
  headings of its Markdown if the folder is in `processedDirs` (`astro.config.mjs`).
- The header is full. After adding a link, check it at 320, 360, 390, 600, 616, 800 and 1000 px, on the front page too: that
  one has no menu and shows its links on a phone.
- The wiki describes `main`. A change to a command, permission, parameter, setting or default changes its page too.
- `npm run check` builds and then checks every link, anchor, picture and heading of `dist/` (`scripts/check-site.mjs`).
  A missing capture fails the build.
- The front page only shows commands that do the same in the latest release and on `main`, or labels them.
- `--hk-gutter` is the outer edge of both layouts. Starlight's menu, header and article widths are set from it, so the
  header stands still between the front page and the others.
- Pagefind keeps saying "Searching" when its index does not arrive, and for an unknown word it finds pages with a part of
  it ("rolback" gave "r:"). `src/scripts/search.ts` notices both and shows a sentence and a list of pages. It also puts the
  sections whose title has the searched words first: Pagefind lists a page's three best sections in the order of the page.
  It reads Pagefind's own markup, so try it again after an update of Starlight: block `pagefind/index/` in the browser and
  search, then search for "rolback", "house destroyed" (no page has both words) and "griefed house".
- Table headings are kept out of the search (`tables.mjs`), because an excerpt would print them like a sentence. A short
  word that should lead to one page can carry `data-pagefind-weight`, as `/he rb` does on the page about rollbacks.
- A headless browser hides scrollbars. Start it without `--hide-scrollbars` to see what most Windows users see.
- Search ranking: `termFrequency: 1` in `astro.config.mjs` put the wanted page first for 23 of 24 test queries, Starlight's
  own 0.1 for 21. Test with real queries after a change, for example "griefed house", "lost item" and "purge".
- `h1#_top` belongs to Starlight's "On this page" script. The `data-pagefind-meta` in `PageTitle.astro` tells the search that
  this is the page itself; without it a result lists its title twice.
- Do not hide search words in a page. Pagefind prints the text around a match, so readers would see the list.
- Starlight sets its colours on `::backdrop` too. Overriding them on `:root` does not reach a dialog's backdrop.
- The look is written down in `wiki/.tastemaker/style-lock.md`, the values are in `src/styles/theme.css`.

## Commands for a database server

- The commands of `admin/database-server` and `admin/disk` were run as printed on 2026-12-28, on fresh machines: containers
  of Ubuntu and Debian with systemd as process 1, which need no privileged mode with `--security-opt
  writable-cgroups=true --tmpfs /run --tmpfs /run/lock --cap-add NET_ADMIN --cap-add NET_RAW` (the last two for `ufw`).
  Remove `/usr/sbin/policy-rc.d` first, or a package does not start its service. MariaDB of Ubuntu 26.04 does not start in
  such a container. Paper then connected with the page's `config.yml` and showed the disk in `/he status`. Do that again
  after changing a command.
- A Docker network with the gateway `10.0.0.10` makes the host the game server of the page.
- MySQL's own certificate has no name in it, so `verify-full` refuses it and only `verify-ca` works.

## Publishing

- `.github/workflows/wiki.yml` builds on pull requests that touch `wiki/` and publishes from `main` only. The
  repository setting Pages > Source must be "GitHub Actions".
- Pages caches for ten minutes. A change can take that long to show.

## Captures

Every picture and clip is a real capture: Paper 1.21.11, the vanilla client, and bots for the other players. Nothing is
composited. Crop, scale, trim, re-encode and re-time only.

- The off-screen client draws one to three frames per second, so the clips are re-timed. `inspector.mp4` and `preview.mp4` are
  sped up. `rollback.mp4` is slower than life: the rollback of 931 blocks takes 0.6 to 1.3 s with the default settings,
  and was recorded with `rollback.blocks-per-tick: 3` and `/tick rate 2`. Their captions say so. Keep it that way.
- The cottage is scenery from a data pack function. Do not caption it as a player's build.
- Stills are WebP at quality 82, 1600 wide or a crop of that at the game's own pixels, so that chat text stays sharp.
  Clips are 1280 by 720 H.264 without sound, 1 to 2 MB each, with their first frame as the poster.
- The kit (world, data pack, bot story, camera and encoder scripts) is in `~/.cache/hawkeye-ref/wiki-capture` on this
  host; it may be cleared. It drives `mc-ai-e2e` (`MC_AI_E2E_HOME=~/.cache/mc-ai-e2e-home`,
  `MC_AI_E2E_CONFIG=<kit>/mc-ai-e2e.toml`, `up --jar build/libs/Hawkeye-*.jar --overlay <kit>/overlay` with the players
  Alex, Griefer and Steve). Then set `SD` in `env.sh` to the printed server folder and run `setup.sh`, `story.sh`,
  `vandal.sh` and `roof.sh`; `room.sh`, `room-story.sh` and `near-story.sh` make the store room.
- Cameras (x y z yaw pitch): the before and after pair and the rollback clip -478 74.6 -800 146 6 with a field of view of
  60; `lookup-results`, both `rollback-preview` pictures and the preview clip -480 77 -800.5 127 27; `rollback-result`
  -504 76.5 -802 215 22; the store room stills 5.2 41.1 3.2 8 14.
- `/he undo` brings the ruin back, so a take can be repeated. Run `/kill @e[type=item]` before a picture.
- The TNT breaks different blocks on every run. Take both pictures of a pair in the same run.
- `/locate structure` four times in a row made Paper's watchdog stop the server on this host. The kit's world has the
  village generated already.
- Known and kept out of the pictures: a fence that a rollback brings back next to one that survived the blast can come
  back unconnected (seen once, 2026-12-22, cause not confirmed).
