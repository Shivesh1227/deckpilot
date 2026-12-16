import { plain } from "./richtext";
import { Deck, LIMITS, Slide, SlideStyle } from "./types";

const ALPHABET = "abcdefghijklmnopqrstuvwxyz0123456789";

/** Matches the backend slide id pattern ^s_[a-z0-9]{8}$ */
export function newSlideId(): string {
  let out = "s_";
  for (let i = 0; i < 8; i++) {
    out += ALPHABET[Math.floor(Math.random() * ALPHABET.length)];
  }
  return out;
}

export function newSlide(partial: Partial<Slide> = {}): Slide {
  return { id: newSlideId(), layout: "bullets", title: "New slide", bullets: [""], ...partial };
}

export function starterDeck(): Deck {
  return {
    schemaVersion: 1,
    id: "d_starter01",
    version: 0,
    meta: { title: "My first deck", language: "en", tone: "explainer", themeId: "midnight" },
    slides: [
      newSlide({
        layout: "title",
        title: "My first deck",
        bullets: ["Edit any slide on the right and watch it change here"],
      }),
      newSlide({
        layout: "bullets",
        title: "How this works",
        bullets: [
          "Pick a slide in the strip on the left",
          "Change its title and bullets in the panel",
          "Download the .pptx when you are happy",
        ],
        notes: "Speaker notes go here. They show up in PowerPoint's notes pane.",
      }),
      newSlide({ layout: "closing", title: "Thank you", bullets: ["Questions?"] }),
    ],
  };
}

/** Clean the editable deck into what the backend schema accepts (no blank bullets, no empty optionals). */
export function toPayload(deck: Deck): Deck {
  return {
    ...deck,
    meta: {
      ...deck.meta,
      title: deck.meta.title.trim(),
      ...(deck.meta.audience?.trim() ? { audience: deck.meta.audience.trim() } : { audience: undefined }),
      font: deck.meta.font || undefined,
    },
    slides: deck.slides.map((s) => {
      const out: Slide = {
        id: s.id,
        layout: s.layout,
        title: s.title.trim(),
        bullets: s.bullets.map((b) => b.trim()).filter((b) => plain(b).trim().length > 0),
      };
      const style = cleanStyle(s.style);
      if (style) {
        // Clamp to the backend ranges (a half-typed size like "1" must not be rejected).
        const clamp = (v: number | undefined, lo: number, hi: number) =>
          v === undefined ? undefined : Math.min(hi, Math.max(lo, v));
        style.titleSize = clamp(style.titleSize, 12, 96);
        style.bodySize = clamp(style.bodySize, 10, 60);
        style.lineSpacing = clamp(style.lineSpacing, 0.8, 3);
        out.style = cleanStyle(style);
      }
      if (s.source) out.source = s.source;
      if (s.sourceChunks?.length) out.sourceChunks = s.sourceChunks;
      if (s.notes && s.notes.trim()) out.notes = s.notes.trim();
      if (s.image && s.image.keyword.trim()) out.image = { ...s.image, keyword: s.image.keyword.trim() };
      return out;
    }),
  };
}

/** Quick local checks so the user sees problems before a round trip. Backend still validates. */
export function localProblems(deck: Deck): string[] {
  const problems: string[] = [];
  if (!deck.meta.title.trim()) problems.push("Deck title is empty.");
  if (deck.slides.length === 0) problems.push("Add at least one slide.");
  if (deck.slides.length > LIMITS.maxSlides) problems.push(`A deck can have at most ${LIMITS.maxSlides} slides.`);
  deck.slides.forEach((s, i) => {
    const title = plain(s.title).trim();
    if (!title) problems.push(`Slide ${i + 1} has no title.`);
    else if (title.length > LIMITS.slideTitle) problems.push(`Slide ${i + 1}: the title is longer than ${LIMITS.slideTitle} characters.`);
    s.bullets.forEach((b, j) => {
      if (plain(b).trim().length > LIMITS.bullet)
        problems.push(`Slide ${i + 1}, bullet ${j + 1} is longer than ${LIMITS.bullet} characters.`);
    });
  });
  return problems;
}

/** Drops empty style fields; undefined when nothing is set. */
export function cleanStyle(st?: SlideStyle): SlideStyle | undefined {
  if (!st) return undefined;
  const out: SlideStyle = {};
  for (const [k, v] of Object.entries(st) as [keyof SlideStyle, SlideStyle[keyof SlideStyle]][]) {
    if (v !== undefined && v !== null && v !== "" && !(typeof v === "number" && Number.isNaN(v))) {
      (out as Record<string, unknown>)[k] = v;
    }
  }
  return Object.keys(out).length ? out : undefined;
}
