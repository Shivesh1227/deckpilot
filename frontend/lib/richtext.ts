/**
 * Inline formatting in titles and bullets: **bold**, *italic*, __underline__, ~~strike~~; "\*" is a literal "*".
 * A marker only counts when a matching closing marker follows, so "5 * 3" stays plain.
 * Mirrors backend RichText.java; keep both in sync.
 */
export interface Span {
  text: string;
  bold: boolean;
  italic: boolean;
  underline: boolean;
  strike: boolean;
}

export type Mark = "bold" | "italic" | "underline" | "strike";

export const MARKERS: Record<Mark, string> = { bold: "**", italic: "*", underline: "__", strike: "~~" };
const ORDER = ["**", "__", "~~", "*"];
const ESCAPABLE = "*_~\\";

function markerAt(s: string, p: number): string | null {
  for (const m of ORDER) if (s.startsWith(m, p)) return m;
  return null;
}

function hasClosing(s: string, from: number, m: string): boolean {
  let p = from;
  while (p < s.length) {
    if (s[p] === "\\") {
      p += 2;
      continue;
    }
    const at = markerAt(s, p);
    if (at === m) return p > from;
    p += at ? at.length : 1;
  }
  return false;
}

export function parse(s: string): Span[] {
  const out: Span[] = [];
  const st = { b: false, i: false, u: false, s: false };
  let cur = "";
  let p = 0;
  const flush = () => {
    if (cur) out.push({ text: cur, bold: st.b, italic: st.i, underline: st.u, strike: st.s });
    cur = "";
  };
  while (p < s.length) {
    const c = s[p];
    if (c === "\\" && p + 1 < s.length && ESCAPABLE.includes(s[p + 1])) {
      cur += s[p + 1];
      p += 2;
      continue;
    }
    const m = markerAt(s, p);
    if (m) {
      const key = m === "**" ? "b" : m === "__" ? "u" : m === "~~" ? "s" : "i";
      if (st[key] || hasClosing(s, p + m.length, m)) {
        flush();
        st[key] = !st[key];
        p += m.length;
        continue;
      }
    }
    cur += c;
    p++;
  }
  flush();
  return out;
}

/** Visible text without markers; limits are counted on this. */
export function plain(s: string): string {
  return parse(s)
    .map((x) => x.text)
    .join("");
}

/**
 * Toggles a mark around the selection [start, end) of value.
 * Returns the new value and the new selection. With no selection, inserts an empty pair with the cursor inside.
 */
export function toggleMark(
  value: string,
  start: number,
  end: number,
  mark: Mark,
): { value: string; start: number; end: number } {
  const m = MARKERS[mark];
  const sel = value.slice(start, end);
  // Already wrapped just outside the selection: unwrap.
  const before = value.slice(Math.max(0, start - m.length), start);
  const after = value.slice(end, end + m.length);
  const italicSafe = (i: number) => mark !== "italic" || value[i] !== "*"; // do not split a "**"
  if (
    before === m &&
    after === m &&
    italicSafe(start - m.length - 1) &&
    italicSafe(end + m.length)
  ) {
    return {
      value: value.slice(0, start - m.length) + sel + value.slice(end + m.length),
      start: start - m.length,
      end: end - m.length,
    };
  }
  // The selection itself includes the markers: unwrap.
  if (sel.length >= 2 * m.length && sel.startsWith(m) && sel.endsWith(m)) {
    const inner = sel.slice(m.length, sel.length - m.length);
    return { value: value.slice(0, start) + inner + value.slice(end), start, end: start + inner.length };
  }
  if (start === end) {
    return { value: value.slice(0, start) + m + m + value.slice(end), start: start + m.length, end: start + m.length };
  }
  // Keep surrounding spaces outside the markers.
  const lead = sel.length - sel.trimStart().length;
  const trail = sel.length - sel.trimEnd().length;
  const core = sel.trim();
  const next = value.slice(0, start) + sel.slice(0, lead) + m + core + m + sel.slice(sel.length - trail) + value.slice(end);
  return { value: next, start: start + lead + m.length, end: start + lead + m.length + core.length };
}
