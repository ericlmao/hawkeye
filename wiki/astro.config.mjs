import { readFileSync } from 'node:fs';
import { satteri } from '@astrojs/markdown-satteri';
import starlight from '@astrojs/starlight';
import { defineConfig } from 'astro/config';
import { wholeParameters, wholeWords } from './src/code/commands.mjs';
import { tables } from './src/code/tables.mjs';
import { hawkeyeDark, hawkeyeLight } from './src/code/themes.mjs';
import { base, links, sections, site } from './src/site.mjs';

const mc = JSON.parse(readFileSync(new URL('./src/code/mc.tmLanguage.json', import.meta.url), 'utf8'));

/** Pages link from the site root ("/guide/lookups/"); GitHub Pages serves the site under `base`. */
const prefixBase = {
  name: 'prefix-base',
  element: {
    filter: ['a'],
    visit(node, context) {
      const href = node.properties?.href;
      if (typeof href === 'string' && href.startsWith('/') && !href.startsWith('//') && !href.startsWith(`${base}/`)) {
        context.setProperty(node, 'href', base + href);
      }
    },
  },
};

/** A figure stays with its unit: "13.5 million" does not end one line with "13.5". */
const wholeFigures = {
  name: 'whole-figures',
  text(node, context) {
    const value = node.value.replace(/(\d) (?=(?:million|billion|percent|(?:milli|micro)?seconds?|minutes?|hours?|days?|bytes?|blocks?|events?|[GMK]B|[mµ]?s)\b)/g, '$1\u00a0');
    if (value !== node.value && context.parent(node)?.tagName !== 'code') context.replaceNode(node, { type: 'text', value });
  },
};

export default defineConfig({
  site,
  base,
  trailingSlash: 'always',
  markdown: {
    processor: satteri({ features: { smartPunctuation: false }, hastPlugins: [prefixBase, wholeWords, wholeFigures, tables] }),
  },
  integrations: [
    starlight({
      // Pages that speak of a word often come first. With Starlight's 0.1 the practice page beat the recipes for "griefed house".
      pagefind: { ranking: { termFrequency: 1 } },
      title: 'Hawkeye',
      description: 'The wiki of Hawkeye, a block logging and rollback plugin for Paper and Folia servers.',
      favicon: '/favicon.png',
      customCss: ['./src/styles/fonts.css', './src/styles/theme.css'],
      head: [
        { tag: 'meta', attrs: { property: 'og:image', content: `${site}${base}/social.png` } },
        { tag: 'meta', attrs: { property: 'og:image:alt', content: 'Hawkeye: block logging, rollbacks and network sync for Paper and Folia' } },
      ],
      social: [{ icon: 'github', label: 'Source code on GitHub', href: links.source }],
      editLink: { baseUrl: `${links.source}/edit/main/wiki/` },
      sidebar: sections.map(({ label, pages }) => ({ label, items: pages })),
      // The updates get links at their headings, as the pages have them.
      markdown: { processedDirs: ['./src/content/updates/'] },
      tableOfContents: { minHeadingLevel: 2, maxHeadingLevel: 3 },
      components: {
        Footer: './src/components/Footer.astro',
        Head: './src/components/Head.astro',
        Header: './src/components/Header.astro',
        Hero: './src/components/home/Hero.astro',
        MobileMenuFooter: './src/components/MobileMenuFooter.astro',
        PageTitle: './src/components/PageTitle.astro',
        Pagination: './src/components/Pagination.astro',
        ThemeSelect: './src/components/ThemeToggle.astro',
      },
      expressiveCode: {
        themes: [hawkeyeDark, hawkeyeLight],
        shiki: { langs: [mc] },
        plugins: [wholeParameters],
        // Commands and messages wrap. Code keeps its lines and scrolls inside its frame.
        defaultProps: { wrap: false, overridesByLang: { mc: { frame: 'none', wrap: true }, 'txt,text': { wrap: true } } },
        styleOverrides: {
          borderRadius: 'var(--hk-radius)',
          borderColor: 'var(--sl-color-hairline-light)',
          codeFontFamily: 'var(--sl-font-mono)',
          codeFontSize: '0.875rem',
          codeLineHeight: '1.7',
          codePaddingBlock: '0.875rem',
          codePaddingInline: '1.125rem',
          uiFontFamily: 'var(--sl-font)',
          uiFontSize: '0.8125rem',
          frames: {
            shadowColor: 'transparent',
            inlineButtonBorderOpacity: '0',
            tooltipSuccessBackground: 'var(--hk-gold-fill)',
            tooltipSuccessForeground: 'var(--hk-on-gold)',
            editorTabBarBackground: 'var(--sl-color-gray-6)',
            editorActiveTabBackground: 'var(--sl-color-gray-6)',
            editorActiveTabForeground: 'var(--sl-color-gray-3)',
            editorActiveTabIndicatorTopColor: 'transparent',
            editorActiveTabIndicatorBottomColor: 'transparent',
            editorTabBarBorderBottomColor: 'var(--sl-color-hairline-light)',
            terminalTitlebarBackground: 'var(--sl-color-gray-6)',
            terminalTitlebarBorderBottomColor: 'var(--sl-color-hairline-light)',
          },
        },
      },
    }),
  ],
});
