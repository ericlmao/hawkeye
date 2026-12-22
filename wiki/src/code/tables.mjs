// Tables that work on every screen. Each one scrolls inside its own frame, so that a page never gets wider than the
// screen. When the frame is too narrow for its columns, it turns into a list of rows that stand on their own (theme.css).

/** Column titles whose text needs no label once a row stands on its own. */
const SELF_EXPLAINING = new Set(['What it does', 'Effect', 'Selects', 'Records', 'What happened', 'Measures', 'Use it for']);

/** First columns of two-column tables that compare: these stay side by side on a phone. */
const COMPARING = new Set(['Shared', 'Recorded', 'Reversed', 'Comes over', 'In CoreProtect', 'Minecraft']);

const elements = (node, ...names) => (node?.children ?? []).filter(child => child.type === 'element' && names.includes(child.tagName));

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
      // The search would print the titles of the columns as if they were a sentence.
      if (head) context.setProperty(head, 'data-pagefind-ignore', '');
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
          if (!stack || column === 0) return;
          if (pair || SELF_EXPLAINING.has(titles[column])) context.setProperty(cell, 'data-main', '');
          else context.setProperty(cell, 'data-label', titles[column]);
        });
      });
      // How much room the columns need (theme.css): a setting with its limits more than a page has, four columns with a
      // sentence in one of them more than four columns of figures, two columns little unless the names are long.
      const names = elements(body, 'tr').map(row => context.textContent(elements(row, 'td')[0]));
      const kind = titles.includes('Allowed') ? ['settings']
        : titles.length > 3 && titles.some(title => SELF_EXPLAINING.has(title)) ? ['broad']
          : pair ? ['pair', ...(names.some(name => name.split(/\s/).some(word => word.length > 28)) ? ['long-names'] : [])] : [];
      if (stack) context.setProperty(table, 'className', ['stack']);
      context.wrapNode(table, { type: 'element', tagName: 'div', properties: { className: ['hk-table', ...kind], 'data-about': titles.join(', ') }, children: [] });
    },
  },
};
