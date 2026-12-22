// Tables that work on every screen. Each one scrolls inside its own frame, so that a page never gets wider than the
// screen. When the frame is too narrow for its columns, it turns into a list of rows that stand on their own (theme.css).

/** Column titles whose text needs no label once a row stands on its own. */
const SELF_EXPLAINING = new Set(['What it does', 'Effect', 'Selects', 'Records', 'What happened', 'Measures', 'Use it for']);

/** First columns of two-column tables that compare: these stay side by side on a phone. */
const COMPARING = new Set(['Shared', 'Recorded', 'Reversed', 'Comes over', 'In CoreProtect', 'Minecraft']);

const LONG = 28;

const elements = (node, ...names) => (node?.children ?? []).filter(child => child.type === 'element' && names.includes(child.tagName));

function* descend(node) {
  for (const child of node.children ?? []) {
    yield child;
    yield* descend(child);
  }
}

/** Breaks a command only at its spaces, so "/he rollback u:Alex" never splits after a slash. Only an address longer than LONG may. */
function keepWordsWhole(cell, isName, context) {
  for (const code of [...descend(cell)].filter(node => node.type === 'element' && node.tagName === 'code')) {
    const [text] = code.children;
    if (code.children.length !== 1 || text.type !== 'text') continue;
    if (!/[-/]/.test(text.value) && text.value.length <= LONG) continue;
    context.replaceNode(
      text,
      text.value.split(/( +)/).filter(Boolean).map(part =>
        part.trim()
          ? { type: 'element', tagName: 'span', properties: { className: [isName || part.length <= LONG ? 'whole' : 'long'] }, children: [{ type: 'text', value: part }] }
          : { type: 'text', value: part }),
    );
  }
}

export const tables = {
  name: 'tables',
  element: {
    filter: ['table'],
    visit(table, context) {
      const [head] = elements(table, 'thead');
      const [body] = elements(table, 'tbody');
      const titles = elements(elements(head, 'tr')[0], 'th').map(title => context.textContent(title).trim());
      const pair = titles.length === 2;
      const stack = !pair || !COMPARING.has(titles[0]);

      // The narrow layout takes the table apart with CSS; the roles keep it a table for screen readers.
      const role = (node, value) => stack && node && context.setProperty(node, 'role', value);
      role(table, 'table');
      role(head, 'rowgroup');
      role(body, 'rowgroup');
      elements(head, 'tr').forEach(row => {
        role(row, 'row');
        elements(row, 'th').forEach(cell => role(cell, 'columnheader'));
      });
      elements(body, 'tr').forEach(row => {
        role(row, 'row');
        elements(row, 'td').forEach((cell, column) => {
          role(cell, 'cell');
          keepWordsWhole(cell, column === 0, context);
          if (!stack || column === 0) return;
          if (pair || SELF_EXPLAINING.has(titles[column])) context.setProperty(cell, 'data-main', '');
          else context.setProperty(cell, 'data-label', titles[column]);
        });
      });
      // Four columns with a sentence in one of them need more room than four columns of figures.
      const broad = titles.length > 3 && titles.some(title => SELF_EXPLAINING.has(title));
      const kind = broad ? ['broad'] : pair ? ['pair'] : [];
      if (stack) context.setProperty(table, 'className', ['stack']);
      context.wrapNode(table, { type: 'element', tagName: 'div', properties: { className: ['hk-table', ...kind], 'data-about': titles.join(', ') }, children: [] });
    },
  },
};
