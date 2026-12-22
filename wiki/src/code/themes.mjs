// Code colours from Hawkeye's own palette: the banner's gold, its warm greys, and the greens of the world in its pictures.
const theme = (name, type, c) => ({
  name,
  type,
  colors: { 'editor.background': c.bg, 'editor.foreground': c.text },
  settings: [
    { settings: { foreground: c.text, background: c.bg } },
    { scope: ['comment', 'punctuation.definition.comment'], settings: { foreground: c.muted } },
    { scope: ['variable.parameter.mc', 'punctuation.definition.command.mc'], settings: { foreground: c.muted } },
    { scope: ['entity.name.function.mc'], settings: { foreground: c.strong } },
    { scope: ['keyword', 'storage', 'entity.name.tag', 'support.type.property-name', 'meta.object-literal.key'], settings: { foreground: c.gold } },
    { scope: ['constant', 'entity.name.function', 'support.function', 'entity.name.type', 'support.class'], settings: { foreground: c.teal } },
    { scope: ['string', 'markup.inline.raw'], settings: { foreground: c.text } },
    { scope: ['string.quoted.double.java', 'string.quoted.single', 'string.regexp', 'string.quoted.double.yaml'], settings: { foreground: c.green } },
    { scope: ['punctuation', 'keyword.operator', 'meta.brace'], settings: { foreground: c.muted } },
  ],
});

export const hawkeyeDark = theme('hawkeye-dark', 'dark', {
  bg: '#1c1612', text: '#e9e1d6', strong: '#faf7f2', muted: '#a99b8b', gold: '#f2b632', teal: '#8fd0c2', green: '#b9cf8a',
});
export const hawkeyeLight = theme('hawkeye-light', 'light', {
  bg: '#f3ecdf', text: '#33281f', strong: '#1a1410', muted: '#665749', gold: '#7a5000', teal: '#1d6657', green: '#46601a',
});
