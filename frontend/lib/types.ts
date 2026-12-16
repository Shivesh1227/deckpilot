export type LayoutId = "title" | "bullets" | "two_column" | "image_left" | "quote" | "closing";
export type Tone = "formal" | "casual" | "technical" | "investor_pitch" | "explainer";

export const LAYOUTS: { id: LayoutId; label: string; hint: string }[] = [
  { id: "title", label: "Title", hint: "Opening slide. Bullets become the subtitle." },
  { id: "bullets", label: "Bullets", hint: "Heading with up to 5 bullet points." },
  { id: "two_column", label: "Two columns", hint: "Bullets are split evenly into two columns." },
  { id: "image_left", label: "Image left", hint: "Image on the left (placeholder for now), bullets on the right." },
  { id: "quote", label: "Quote", hint: "Only the first bullet is used, shown as a large quote." },
  { id: "closing", label: "Closing", hint: "Last slide, same look as Title." },
];

export const TONES: { id: Tone; label: string }[] = [
  { id: "formal", label: "Formal" },
  { id: "casual", label: "Casual" },
  { id: "technical", label: "Technical" },
  { id: "investor_pitch", label: "Investor pitch" },
  { id: "explainer", label: "Explainer" },
];

// Mirrors deck.schema.json on the backend. The backend stays the source of truth.
export const LIMITS = {
  maxSlides: 30,
  maxBullets: 5,
  deckTitle: 100,
  slideTitle: 70,
  bullet: 140,
  notes: 600,
  imageKeyword: 40,
  maxTemplateMb: Number(process.env.NEXT_PUBLIC_MAX_TEMPLATE_MB ?? 15), // keep in sync with spring.servlet.multipart.max-file-size on the backend
  // Raw length including formatting markers (the visible limits above are what the user sees).
  slideTitleRaw: 120,
  bulletRaw: 220,
} as const;

// Mirrors Fonts.java on the backend.
export const FONTS = [
  "Calibri",
  "Arial",
  "Georgia",
  "Times New Roman",
  "Verdana",
  "Trebuchet MS",
  "Tahoma",
  "Garamond",
  "Courier New",
  "Nirmala UI",
  "Mangal",
] as const;

export type Align = "left" | "center" | "right";

/** Per-slide text style; every field optional, falls back to the theme (or the uploaded file's design). */
export interface SlideStyle {
  titleFont?: string;
  titleSize?: number;
  titleColor?: string;
  titleAlign?: Align;
  bodyFont?: string;
  bodySize?: number;
  bodyColor?: string;
  bodyAlign?: Align;
  lineSpacing?: number;
  background?: string;
}

export interface SlideImage {
  keyword: string;
  url?: string;
  credit?: string;
}

export interface Slide {
  id: string;
  layout: LayoutId;
  title: string;
  bullets: string[];
  notes?: string;
  image?: SlideImage;
  sourceChunks?: string[];
  /** 1-based slide number in the uploaded .pptx (only for slides opened with "Edit this presentation"). */
  source?: number;
  style?: SlideStyle;
}

export interface DeckMeta {
  title: string;
  language: "en" | "hi";
  tone: Tone;
  themeId: string;
  audience?: string;
  /** Deck-wide font, overrides the theme's fonts. */
  font?: string;
}

export interface Deck {
  schemaVersion: 1;
  id: string;
  version: number;
  meta: DeckMeta;
  slides: Slide[];
}

/** A document attached to the AI chat (kept on the server for a few hours). */
export interface SourceInfo {
  id: string;
  name: string;
  chars: number;
  words: number;
  chunks: number;
}

export interface TemplateInfo {
  slideSizePt: { width: number; height: number };
  existingSlides: number;
  layouts: { master: number; name: string; type: string; placeholders: string[] }[];
  mapping: Record<string, string>;
}
