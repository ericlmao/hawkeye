// Facts the whole site shares. Paths are served under `base` on GitHub Pages.
export const site = 'https://ericlmao.github.io';
export const base = '/hawkeye';

/** The newest release. It needs an update in src/content/updates. `<NewerThan release="…" />` labels disappear once this moves past the release they name. */
export const latestRelease = '26.4';

export const links = {
  source: 'https://github.com/ericlmao/hawkeye',
  issues: 'https://github.com/ericlmao/hawkeye/issues',
  download: 'https://modrinth.com/plugin/hawkeye',
  devBuilds: 'https://ci.moonrise.gg/job/hawkeye/job/main/lastSuccessfulBuild/',
  changelog: 'https://github.com/ericlmao/hawkeye/blob/main/CHANGELOG.md',
};

/** The menu, the page index on the front page and the previous/next links, in reading order. */
export const sections = [
  { label: 'Start', pages: ['start/install', 'start/first-steps', 'start/coreprotect'] },
  { label: 'Staff guide', pages: ['guide/inspector', 'guide/lookups', 'guide/rollbacks', 'guide/find-items', 'guide/recipes'] },
  {
    label: 'Reference',
    pages: ['reference/commands', 'reference/parameters', 'reference/recorded', 'reference/configuration', 'reference/messages', 'reference/versions'],
  },
  {
    label: 'Run the server',
    pages: ['admin/storage', 'admin/database-server', 'admin/network', 'admin/global-settings', 'admin/worldedit', 'admin/errors', 'admin/disk', 'admin/automatic-updates', 'admin/performance'],
  },
  { label: 'Develop', pages: ['dev/api', 'dev/updates', 'dev/dev-mode'] },
  { label: 'Help', pages: ['help/faq'] },
];

/** A root-relative address of this site ("/guide/lookups/") with the base in front. */
export const url = path => base + (path.startsWith('/') ? path : `/${path}`);
