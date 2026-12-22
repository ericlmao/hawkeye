// What Starlight's search window (Pagefind) leaves open: it says "Searching for ..." for good when its index does not
// arrive, it shows pages for a word that nobody wrote, and it loses the focus of the keyboard in a few places.

const words = (text: string) => text.toLowerCase().match(/[\p{L}\p{N}]+/gu) ?? [];

/** Whether one of the texts holds the start of the word, also when the word is a plural: "ores" is in "diamond_ore". */
const within = (word: string, texts: string[]) =>
  [word, word.replace(/s$/, ''), word.replace(/es$/, '')].some(form => form.length > 2 && texts.some(text => text.includes(form.slice(0, 4))));

/** @param help the list of pages that stands under an empty field, with one sentence for each `data-search` state */
export function completeSearch(frame: HTMLElement, help: HTMLElement) {
  const dialog = frame.closest('dialog')!;
  const field = () => frame.querySelector<HTMLInputElement>('.pagefind-ui__search-input');
  const links = () => frame.querySelectorAll<HTMLElement>('.pagefind-ui__result-link');
  const message = () => frame.querySelector('.pagefind-ui__message')?.textContent?.trim() ?? '';

  /** Undefined while Pagefind still works on it. */
  const state = () => {
    const query = field()?.value.trim();
    if (query === undefined) return undefined;
    if (query === '') return 'empty';
    const nothing = words(query).length > 1 ? 'not-all' : 'nothing';
    if (/^No /.test(message())) return nothing;
    if (!links().length) return undefined;
    if (frame.querySelector('.pagefind-ui__loading')) return 'found';
    // Pagefind shortens an unknown word until something matches: "rolback" finds "r:".
    const long = words(query).filter(word => word.length > 3);
    const marked = [...frame.querySelectorAll('mark')].map(mark => mark.textContent!.toLowerCase());
    return long.length && !long.some(word => within(word, marked)) ? nothing : 'found';
  };

  let timer: number | undefined;
  const check = () => {
    clearTimeout(timer);
    const now = state();
    if (now) frame.dataset.search = now;
    else {
      if (frame.dataset.search !== 'failed') delete frame.dataset.search;
      timer = window.setTimeout(() => (frame.dataset.search = 'failed'), 4000);
    }
    frame.querySelectorAll<HTMLElement>('.pagefind-ui__result').forEach(result => tidy(result, words(field()?.value ?? '')));
  };
  frame.addEventListener('input', check);
  new MutationObserver(check).observe(frame, { childList: true, subtree: true, characterData: true });
  new MutationObserver(() => {
    if (!dialog.open) return;
    check();
    field()?.select();
  }).observe(dialog, { attributeFilter: ['open'] });

  // Before Pagefind's own handlers, which change the list at once.
  frame.addEventListener('click', event => {
    const target = event.target as Element;
    if (target.closest('.pagefind-ui__search-clear')) requestAnimationFrame(() => field()?.focus());
    // From the keyboard, "Load more results" leads to the first new one.
    if (event.detail === 0 && target.closest('.pagefind-ui__button')) {
      const shown = frame.querySelectorAll('.pagefind-ui__result').length;
      const loaded = new MutationObserver(() => {
        const next = frame.querySelectorAll('.pagefind-ui__result')[shown]?.querySelector<HTMLElement>('.pagefind-ui__result-link');
        if (!next) return;
        next.focus();
        loaded.disconnect();
      });
      loaded.observe(frame, { childList: true, subtree: true });
    }
  }, true);
  help.querySelector('button')!.addEventListener('click', () => location.reload());
}

/**
 * Sections whose title has the words of the search come first. The text of a result often starts with the end of the title
 * above it, and a section can repeat the text of its page.
 */
function tidy(result: HTMLElement, query: string[]) {
  const sections = [...result.querySelectorAll<HTMLElement>('.pagefind-ui__result-nested')];
  const fits = new Map(sections.map(section => {
    const title = words(section.querySelector('.pagefind-ui__result-link')!.textContent!);
    return [section, query.filter(word => title.includes(word) || within(word, title)).length];
  }));
  const sorted = [...sections].sort((a, b) => fits.get(b)! - fits.get(a)!);
  if (sorted.some((section, i) => section !== sections[i])) sections[0].before(...sorted);

  for (const text of result.querySelectorAll<HTMLElement>('.pagefind-ui__result-excerpt')) {
    const title = text.previousElementSibling?.textContent?.trim().split(/\s+/) ?? [];
    const start = text.textContent!.trimStart();
    const repeated = title.map((_, i) => `${title.slice(i).join(' ')}.`).find(end => start.startsWith(end));
    if (!repeated) continue;
    let left = text.textContent!.length - start.length + repeated.length;
    const parts = document.createTreeWalker(text, NodeFilter.SHOW_TEXT);
    while (left > 0 && parts.nextNode()) {
      const part = parts.currentNode as Text;
      const cut = Math.min(left, part.data.length);
      part.data = part.data.slice(cut);
      left -= cut;
    }
  }
  // Pagefind cuts the text around a match and does not show that it did.
  for (const text of result.querySelectorAll('.pagefind-ui__result-excerpt')) text.toggleAttribute('data-cut', /^\s*\p{Ll}/u.test(text.textContent!));
  const [page, ...others] = [...result.querySelectorAll<HTMLElement>('.pagefind-ui__result-excerpt')];
  if (page && !page.closest('.pagefind-ui__result-nested')) page.hidden = others.some(other => other.textContent === page.textContent);
}
