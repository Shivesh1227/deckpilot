import type { CSSProperties } from "react";
import { parse } from "@/lib/richtext";
import { themeById } from "@/lib/themes";
import type { Slide, SlideStyle } from "@/lib/types";

/**
 * CSS version of what PptxRenderer draws. Positions are the renderer's point values on a 960x540 canvas,
 * converted to percentages; font sizes use cqw (1% of the slide width) so the text scales with the slide.
 * Slide style (fonts, sizes, colors, alignment, line spacing, background) and inline formatting match the renderer.
 */
const W = 960;
const H = 540;
const MARGIN = 56;

const box = (x: number, y: number, w: number, h: number): CSSProperties => ({
  position: "absolute",
  left: `${(x / W) * 100}%`,
  top: `${(y / H) * 100}%`,
  width: `${(w / W) * 100}%`,
  height: `${(h / H) * 100}%`,
});
const pt = (n: number) => `${(n / W) * 100}cqw`;
const family = (font?: string) => (font ? `"${font}", Carlito, Calibri, Arial, sans-serif` : undefined);

interface Props {
  slide: Slide;
  deckTitle: string;
  index: number;
  total: number;
  themeId: string;
  deckFont?: string;
}

/** Renders markup (**bold** etc.) as formatted text. */
export function Rich({ text }: { text: string }) {
  return (
    <>
      {parse(text).map((s, i) => {
        const deco = [s.underline && "underline", s.strike && "line-through"].filter(Boolean).join(" ");
        return s.bold || s.italic || deco ? (
          <span
            key={i}
            style={{
              fontWeight: s.bold ? 700 : undefined,
              fontStyle: s.italic ? "italic" : undefined,
              textDecoration: deco || undefined,
            }}
          >
            {s.text}
          </span>
        ) : (
          <span key={i}>{s.text}</span>
        );
      })}
    </>
  );
}

interface Fx {
  title: (dflt: number) => CSSProperties;
  body: (dflt: number) => CSSProperties;
  titleAlign?: SlideStyle["titleAlign"];
}

function fx(st: SlideStyle, deckFont?: string): Fx {
  return {
    title: (dflt) => ({
      fontSize: pt(st.titleSize ?? dflt),
      fontFamily: family(st.titleFont ?? deckFont),
      color: st.titleColor,
      textAlign: st.titleAlign,
    }),
    body: (dflt) => ({
      fontSize: pt(st.bodySize ?? dflt),
      fontFamily: family(st.bodyFont ?? deckFont),
      color: st.bodyColor,
      textAlign: st.bodyAlign,
      lineHeight: st.lineSpacing ? 1.2 * st.lineSpacing : undefined,
    }),
    titleAlign: st.titleAlign,
  };
}

function Bullets({ items, style }: { items: string[]; style: CSSProperties }) {
  const shown = items.filter((b) => b.trim().length > 0);
  return (
    <ul className="s-list" style={style}>
      {shown.map((b, i) => (
        <li key={i}>
          <Rich text={b} />
        </li>
      ))}
    </ul>
  );
}

function Heading({ title, f }: { title: string; f: Fx }) {
  const ruleX =
    f.titleAlign === "center" ? MARGIN + (W - 2 * MARGIN - 72) / 2 : f.titleAlign === "right" ? W - MARGIN - 72 : MARGIN;
  return (
    <>
      <h2 className="s-title" style={{ ...box(MARGIN, 44, W - 2 * MARGIN, 60), ...f.title(32) }}>
        <Rich text={title} />
      </h2>
      <div className="s-rule" style={box(ruleX, 108, 72, 4)} />
    </>
  );
}

export default function SlidePreview({ slide, deckTitle, index, total, themeId, deckFont }: Props) {
  const t = themeById(themeId);
  const st = slide.style ?? {};
  const f = fx(st, deckFont);
  const vars = {
    "--s-bg": st.background ?? t.background,
    "--s-title": t.title,
    "--s-text": t.text,
    "--s-accent": t.accent,
    "--s-muted": t.muted,
    fontFamily: family(deckFont),
  } as CSSProperties;

  let body: React.ReactNode;
  switch (slide.layout) {
    case "title":
    case "closing":
      body = (
        <>
          <div className="s-bar" style={box(0, 0, 14, H)} />
          <h2 className="s-title" style={{ ...box(MARGIN + 20, 170, W - 2 * MARGIN - 20, 120), ...f.title(44) }}>
            <Rich text={slide.title} />
          </h2>
          <div className="s-sub" style={{ ...box(MARGIN + 20, 300, W - 2 * MARGIN - 20, 100), ...f.body(20) }}>
            {slide.bullets
              .filter((b) => b.trim())
              .map((b, i) => (
                <div key={i}>
                  <Rich text={b} />
                </div>
              ))}
          </div>
        </>
      );
      break;
    case "two_column": {
      const items = slide.bullets.filter((b) => b.trim());
      const mid = Math.ceil(items.length / 2);
      const colW = (W - 2 * MARGIN - 32) / 2;
      body = (
        <>
          <Heading title={slide.title} f={f} />
          <div style={box(MARGIN, 140, colW, H - 200)}>
            <Bullets items={items.slice(0, mid)} style={f.body(22)} />
          </div>
          <div style={box(MARGIN + colW + 32, 140, colW, H - 200)}>
            <Bullets items={items.slice(mid)} style={f.body(22)} />
          </div>
        </>
      );
      break;
    }
    case "quote": {
      const first = slide.bullets.find((b) => b.trim()) ?? "";
      const q = f.body(34);
      body = (
        <>
          <div className="s-quote-label" style={{ ...box(MARGIN, 60, W - 2 * MARGIN, 50), ...f.title(20) }}>
            <Rich text={slide.title} />
          </div>
          <div
            className="s-quote"
            style={{
              ...box(MARGIN + 30, 160, W - 2 * MARGIN - 60, 240),
              ...q,
              justifyContent: st.bodyAlign === "left" ? "flex-start" : st.bodyAlign === "right" ? "flex-end" : undefined,
            }}
          >
            {first ? <span>“<Rich text={first} />”</span> : ""}
          </div>
        </>
      );
      break;
    }
    case "image_left": {
      const imgW = 300;
      body = (
        <>
          <Heading title={slide.title} f={f} />
          <div className="s-image" style={{ ...box(MARGIN, 140, imgW, H - 200), fontSize: pt(14) }}>
            {slide.image?.keyword ? `[image: ${slide.image.keyword}]` : "[image]"}
          </div>
          <div style={box(MARGIN + imgW + 32, 140, W - 2 * MARGIN - imgW - 32, H - 200)}>
            <Bullets items={slide.bullets} style={f.body(22)} />
          </div>
        </>
      );
      break;
    }
    default:
      body = (
        <>
          <Heading title={slide.title} f={f} />
          <div style={box(MARGIN, 140, W - 2 * MARGIN, H - 200)}>
            <Bullets items={slide.bullets} style={f.body(24)} />
          </div>
        </>
      );
  }

  return (
    <div className="slide" style={vars}>
      {body}
      {slide.layout !== "title" && (
        <>
          <div className="s-foot" style={{ ...box(MARGIN, H - 40, 600, 24), fontSize: pt(11) }}>
            {deckTitle}
          </div>
          <div className="s-foot s-foot-right" style={{ ...box(W - MARGIN - 100, H - 40, 100, 24), fontSize: pt(11) }}>
            {index + 1} / {total}
          </div>
        </>
      )}
    </div>
  );
}
