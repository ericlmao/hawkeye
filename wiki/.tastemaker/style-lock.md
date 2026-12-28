# Style lock: Hawkeye wiki

Established: 2026-12-22. Source: the plugin's own `assets/banner.svg` and `assets/logo.png`.

The values live in `src/styles/theme.css`. This file says what they are for.

## Palette

Both themes ship. The page follows the system until the reader picks one in the header.

| Role | Dark | Light | Contrast on the page |
|---|---|---|---|
| Page | `#120e0b` | `#fcf9f3` | |
| Surface (code, search, tables' code) | `#1c1612` | `#f3ecdf` | |
| Headings | `#faf7f2` | `#1a1410` | over 16:1 |
| Text | `#d8cdc0` | `#3a2f26` | 12.3, 12.4 |
| Muted text | `#a99b8b` | `#665749` | 7.1, 6.6 |
| Links and commands | `#f2b632` | `#744b00` | 10.5, 7.3 |
| Gold cell, borders with meaning | `#f2b632` | `#b57a00` | 10.5, 3.5 (never text) |
| Types and flags in code, notes | `#8fd0c2` | `#1d6657` | 10.9, 6.5 |
| Main button | `#f2b632` with `#1a1206` text | the same | 10.2 |
| Hairlines | `#33291f` | `#dfd3c1` | decorative |

`#7f7163`, the banner's darkest text, fails 4.5:1 on the dark page. Do not use it for text.

## Typography

- Headings: Archivo Variable, 640 to 760, width 106 to 112%. The width axis carries the headings, so do not swap it for
  a font without one.
- Text: IBM Plex Sans. Commands and data: IBM Plex Mono.
- Text 16 px at 1.68, page titles 34 to 46 px, `h2` 27 px, `h3` 20 px.

## Shape

- 3 px corners, 4 px on captures. No shadows and no gradients. Hairlines separate; surfaces only mark code and search.
- The motif is one square cell from the banner: a recorded change. Gold is one that was rolled back. It marks the page
  you are on, the section label above a title, the open question and the size comparison. Nothing else uses it, and the
  other entries of the menu have no square at all.
- The plain squares of the size comparison carry a `gray-4` outline of 3.2:1 or more. The fill alone is too weak.

## Structure

- Front page: Editorial Index. Search bar header (N6), split hero with a before and after capture that bleeds off the right
  edge (H2), four questions with captures (F5), the size comparison at true scale, the index of every page, one footer
  line (Ft2). Each capture carries the command that made it, in a strip with a Copy button.
- Other pages: Starlight's three columns.
- Updates: a list with the date in the left column and the title and a sentence in the right one, as in the index of every
  page. The page of an update starts with one line between hairlines: the date and its links.
- One outer edge, `--hk-gutter`, for both: 20 px below 800 px, 4% of the screen up to 64 px, then a centred grid of 82rem. The
  header stands still between pages, and its search starts where the text of a page starts.
- Tables turn into blocks when they are too narrow for their columns. They never widen the page.
- Scrollbars take the theme's colours and are thin inside the page. Windows and Linux always draw them, so look at the
  site with them too.
- A picture says "Tap to enlarge" below 800 px and where there is no pointer. What the game or the console printed has no copy button.
- What a finger has to hit is 44 px high. A control that needs a script appears with the script.

## Direction

- Wiki for people who run a Minecraft server, mode Read. Variance 5, motion 3, density 5, art direction 7.
- Thesis: the plugin's evidence is the decoration. Every picture is a real capture, and the first screen shows a rollback
  happening.
- Avoid: rows of icon cards, badges above the headline, drawn mock-ups of the game, gradient glows.

## Motion

- `cubic-bezier(0.23, 1, 0.32, 1)`, 140 ms for hover and press.
- GSAP runs on the front page only: the rollback once on arrival, and the squares as they scroll into view.
- Clips play while in view, muted, with a Pause button. With reduced motion nothing starts on its own.

## Assets

- Captures from a Paper server with the real client. How to retake them: `docs/knowledge/wiki.md`.
- Icons: Starlight's own set, header only.
