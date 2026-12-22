// Keeps the parts of a command whole. "a:-block" must not end one line with "a:-" and start the next with "block": who
// types it off a phone would put a space there. Lines break at spaces, and after a comma when a part is longer than a line.
import { h, select, toText } from '@astrojs/starlight/expressive-code/hast';

/** Expressive Code plugin for the blocks that wrap. The copy button copies the source, so it is not affected. */
export const wholeParameters = {
  name: 'whole-parameters',
  hooks: {
    postprocessRenderedLine({ codeBlock, renderData }) {
      const code = ['mc', 'text', 'txt'].includes(codeBlock.language) && select('.code', renderData.lineAst);
      if (!code) return;
      const line = [];
      let word;
      for (const token of code.children) {
        for (const piece of toText(token, { whitespace: 'pre' }).split(/(\s+)/).filter(Boolean)) {
          const colours = token.type === 'element' ? token.properties : {};
          if (!piece.trim()) {
            word = undefined;
            line.push({ type: 'text', value: piece });
            continue;
          }
          if (!word) line.push((word = h('span.whole')));
          piece.split(/(?<=,)/).forEach((part, i) => word.children.push(...(i ? [h('wbr')] : []), h('span', colours, part)));
        }
      }
      code.children = line;
    },
  },
};

const LONG = 28;

/** Sätteri plugin for `code` in a sentence or a table. */
export const wholeWords = {
  name: 'whole-words',
  element: {
    filter: ['code'],
    visit(code, context) {
      const [text] = code.children;
      if (code.children.length !== 1 || text.type !== 'text' || context.parent(code)?.tagName === 'pre') return;
      if (/^[\w.]*$/.test(text.value) && text.value.length <= LONG) return;
      context.replaceNode(
        text,
        text.value.split(/(\s+)/).filter(Boolean).map(part =>
          part.trim()
            ? { type: 'element', tagName: 'span', properties: { className: part.length > LONG ? ['whole', 'long'] : ['whole'] }, children: [{ type: 'text', value: part }] }
            : { type: 'text', value: part }),
      );
    },
  },
};
