// How design/tokens.json keys become CSS custom properties. Shared by
// scripts/generate-design-tokens.mjs (which writes app/src/tokens.css) and
// mobile/tools/generate-fixtures.mjs (which tells the native clients what color
// each CSS variable resolves to), so both read tokens.json the same way.

const cssNames = {
  primary: 'accent',
  onPrimary: 'on-accent',
  page: 'bg',
  peer1: 'peer-1',
  peer2: 'peer-2',
  peer3: 'peer-3',
  peer4: 'peer-4',
};

/** CSS variable name (without `--`) of a tokens.json key. */
export const cssName = (name) =>
  cssNames[name] || name.replace(/[A-Z]/g, (letter) => `-${letter.toLowerCase()}`);

/**
 * CSS-only aliases, declared once on :root: each one resolves to its target token
 * in whichever palette and mode is active.
 */
export const cssAliases = { 'ink-default': 'text', 'ink-accent': 'accent' };
