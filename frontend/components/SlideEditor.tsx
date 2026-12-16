"use client";

import { useEffect, useRef, useState } from "react";
import { ApiError, sourceChunks } from "@/lib/api";
import { cleanStyle } from "@/lib/deck";
import { plain, toggleMark } from "@/lib/richtext";
import type { Mark } from "@/lib/richtext";
import { FONTS, LAYOUTS, LIMITS } from "@/lib/types";
import type { Align, LayoutId, Slide, SlideStyle } from "@/lib/types";

interface Props {
  slide: Slide;
  index: number;
  onChange: (patch: Partial<Slide>) => void;
  /** Copy this slide's text style to every slide. */
  onApplyStyleAll?: (style: SlideStyle | undefined) => void;
  /** Attached source document, to show the passages this slide was built from. */
  sourceId?: string | null;
}

/** Shows the document passages a slide was built from, loaded when opened. */
function SlideSources({ ids, sourceId }: { ids: string[]; sourceId: string | null }) {
  const [texts, setTexts] = useState<{ id: string; text: string }[] | null>(null);
  const [error, setError] = useState("");

  const load = async () => {
    if (texts || !sourceId) return;
    try {
      setTexts(await sourceChunks(sourceId, ids));
    } catch (e) {
      setError(e instanceof ApiError ? e.details.join(" ") : "Could not load the passages.");
    }
  };

  return (
    <details className="field slide-sources" onToggle={(e) => (e.currentTarget.open ? load() : undefined)}>
      <summary>
        Based on {ids.length} passage{ids.length === 1 ? "" : "s"} from the document
      </summary>
      {!sourceId && <p className="hint">The document is not attached any more, so the passages cannot be shown.</p>}
      {error && <p className="hint warn">{error}</p>}
      {sourceId && !texts && !error && <p className="hint">Loading...</p>}
      {texts?.map((t) => (
        <blockquote key={t.id}>
          <span className="hint">{t.id}</span>
          <p>{t.text}</p>
        </blockquote>
      ))}
    </details>
  );
}

function Count({ value, max }: { value: number; max: number }) {
  return (
    <span className="count" data-near={value >= max * 0.85}>
      {value}/{max}
    </span>
  );
}

const MARK_BUTTONS: { mark: Mark; label: string; title: string; style: React.CSSProperties }[] = [
  { mark: "bold", label: "B", title: "Bold (Ctrl+B)", style: { fontWeight: 800 } },
  { mark: "italic", label: "I", title: "Italic (Ctrl+I)", style: { fontStyle: "italic" } },
  { mark: "underline", label: "U", title: "Underline (Ctrl+U)", style: { textDecoration: "underline" } },
  { mark: "strike", label: "S", title: "Strikethrough (Ctrl+Shift+X)", style: { textDecoration: "line-through" } },
];

/** Ctrl/Cmd+B, I, U and Ctrl/Cmd+Shift+X. */
function shortcut(e: React.KeyboardEvent): Mark | null {
  if (!(e.ctrlKey || e.metaKey) || e.altKey) return null;
  const k = e.key.toLowerCase();
  if (!e.shiftKey && k === "b") return "bold";
  if (!e.shiftKey && k === "i") return "italic";
  if (!e.shiftKey && k === "u") return "underline";
  if (e.shiftKey && k === "x") return "strike";
  return null;
}

function AlignButtons({ value, onChange, label }: { value?: Align; onChange: (a?: Align) => void; label: string }) {
  return (
    <div className="seg" role="group" aria-label={label}>
      {(["left", "center", "right"] as Align[]).map((a) => (
        <button
          key={a}
          type="button"
          className="mini"
          aria-pressed={value === a}
          onClick={() => onChange(value === a ? undefined : a)}
        >
          {a[0].toUpperCase() + a.slice(1)}
        </button>
      ))}
    </div>
  );
}

function ColorField({
  id,
  label,
  value,
  onChange,
}: {
  id: string;
  label: string;
  value?: string;
  onChange: (v?: string) => void;
}) {
  return (
    <div className="style-row">
      <label htmlFor={id}>{label}</label>
      <input id={id} type="color" value={value ?? "#000000"} onChange={(e) => onChange(e.target.value.toUpperCase())} />
      {value ? (
        <button type="button" className="mini" onClick={() => onChange(undefined)}>
          Reset
        </button>
      ) : (
        <span className="hint">Theme</span>
      )}
    </div>
  );
}

function SizeField({
  id,
  value,
  min,
  max,
  onChange,
}: {
  id: string;
  value?: number;
  min: number;
  max: number;
  onChange: (v?: number) => void;
}) {
  return (
    <div className="style-row">
      <label htmlFor={id}>Size</label>
      <input
        id={id}
        type="number"
        min={min}
        max={max}
        step={1}
        placeholder="Auto"
        value={value ?? ""}
        onChange={(e) => onChange(e.target.value === "" ? undefined : Number(e.target.value))}
        onBlur={() => value !== undefined && onChange(Math.min(max, Math.max(min, value)))}
      />
      <span className="hint">pt</span>
    </div>
  );
}

function FontField({ id, value, onChange }: { id: string; value?: string; onChange: (v?: string) => void }) {
  return (
    <div className="style-row">
      <label htmlFor={id}>Font</label>
      <select id={id} value={value ?? ""} onChange={(e) => onChange(e.target.value || undefined)}>
        <option value="">Theme / deck font</option>
        {FONTS.map((f) => (
          <option key={f} value={f} style={{ fontFamily: f }}>
            {f}
          </option>
        ))}
      </select>
    </div>
  );
}

export default function SlideEditor({ slide, index, onChange, onApplyStyleAll, sourceId = null }: Props) {
  const refs = useRef<(HTMLInputElement | null)[]>([]);
  const titleRef = useRef<HTMLInputElement>(null);
  /** The text field the formatting buttons act on: "title" or a bullet index. */
  const active = useRef<"title" | number>("title");
  const [focusIdx, setFocusIdx] = useState<number | null>(null);

  useEffect(() => {
    if (focusIdx !== null) {
      refs.current[focusIdx]?.focus();
      setFocusIdx(null);
    }
  }, [focusIdx]);

  const layout = LAYOUTS.find((l) => l.id === slide.layout);
  const atBulletLimit = slide.bullets.length >= LIMITS.maxBullets;
  const st = slide.style ?? {};

  const setStyle = (patch: Partial<SlideStyle>) => onChange({ style: cleanStyle({ ...st, ...patch }) });

  const setBullet = (i: number, value: string) =>
    onChange({ bullets: slide.bullets.map((b, j) => (j === i ? value : b)) });

  const addBullet = (after: number) => {
    if (atBulletLimit) return;
    const next = [...slide.bullets];
    next.splice(after + 1, 0, "");
    onChange({ bullets: next });
    setFocusIdx(after + 1);
  };

  const removeBullet = (i: number) => {
    onChange({ bullets: slide.bullets.filter((_, j) => j !== i) });
    setFocusIdx(Math.max(0, i - 1));
  };

  const applyMark = (mark: Mark) => {
    const target = active.current;
    const el = target === "title" ? titleRef.current : refs.current[target];
    if (!el) return;
    const value = target === "title" ? slide.title : (slide.bullets[target] ?? "");
    const res = toggleMark(value, el.selectionStart ?? value.length, el.selectionEnd ?? value.length, mark);
    const max = target === "title" ? LIMITS.slideTitleRaw : LIMITS.bulletRaw;
    if (res.value.length > max) return;
    if (target === "title") onChange({ title: res.value });
    else setBullet(target, res.value);
    requestAnimationFrame(() => {
      el.focus();
      el.setSelectionRange(res.start, res.end);
    });
  };

  const onFormatKey = (e: React.KeyboardEvent<HTMLInputElement>): boolean => {
    const m = shortcut(e);
    if (!m) return false;
    e.preventDefault();
    applyMark(m);
    return true;
  };

  const hasStyle = !!slide.style && Object.keys(slide.style).length > 0;

  return (
    <div className="editor">
      <h2 className="panel-title">Slide {index + 1}</h2>

      <div className="field">
        <label htmlFor="layout">Layout</label>
        <select id="layout" value={slide.layout} onChange={(e) => onChange({ layout: e.target.value as LayoutId })}>
          {LAYOUTS.map((l) => (
            <option key={l.id} value={l.id}>
              {l.label}
            </option>
          ))}
        </select>
        {layout && <p className="hint">{layout.hint}</p>}
      </div>

      <div className="format-bar" role="toolbar" aria-label="Text formatting">
        {MARK_BUTTONS.map((b) => (
          <button
            key={b.mark}
            type="button"
            className="mini format-btn"
            title={b.title}
            aria-label={b.title}
            style={b.style}
            // Keep the focus and selection in the text field.
            onMouseDown={(e) => e.preventDefault()}
            onClick={() => applyMark(b.mark)}
          >
            {b.label}
          </button>
        ))}
        <span className="hint">Select text in the title or a bullet, then pick a style.</span>
      </div>

      <div className="field">
        <div className="label-row">
          <label htmlFor="slide-title">Title</label>
          <Count value={plain(slide.title).length} max={LIMITS.slideTitle} />
        </div>
        <input
          id="slide-title"
          ref={titleRef}
          type="text"
          value={slide.title}
          maxLength={LIMITS.slideTitleRaw}
          onFocus={() => (active.current = "title")}
          onKeyDown={onFormatKey}
          onChange={(e) => onChange({ title: e.target.value })}
        />
      </div>

      <fieldset className="field bullets">
        <legend>Bullets</legend>
        {slide.bullets.map((b, i) => {
          const len = plain(b).length;
          return (
            <div className="bullet-row" key={i}>
              <input
                ref={(el) => {
                  refs.current[i] = el;
                }}
                type="text"
                aria-label={`Bullet ${i + 1}`}
                value={b}
                maxLength={LIMITS.bulletRaw}
                onFocus={() => (active.current = i)}
                onChange={(e) => setBullet(i, e.target.value)}
                onKeyDown={(e) => {
                  if (onFormatKey(e)) return;
                  if (e.key === "Enter") {
                    e.preventDefault();
                    addBullet(i);
                  } else if (e.key === "Backspace" && b === "" && slide.bullets.length > 0) {
                    e.preventDefault();
                    removeBullet(i);
                  }
                }}
              />
              {len >= LIMITS.bullet * 0.85 && <Count value={len} max={LIMITS.bullet} />}
              <button type="button" className="mini" onClick={() => removeBullet(i)} aria-label={`Remove bullet ${i + 1}`}>
                Remove
              </button>
            </div>
          );
        })}
        <div className="bullet-foot">
          <button type="button" className="btn small" onClick={() => addBullet(slide.bullets.length - 1)} disabled={atBulletLimit}>
            Add bullet
          </button>
          <span className="hint">
            {slide.bullets.length}/{LIMITS.maxBullets}. Press Enter in a bullet to add the next one.
          </span>
        </div>
        {slide.layout === "quote" && slide.bullets.filter((b) => b.trim()).length > 1 && (
          <p className="hint warn">The quote layout only shows the first bullet.</p>
        )}
      </fieldset>

      <details className="field text-style" open={hasStyle || undefined}>
        <summary>Text style{hasStyle ? " (custom)" : ""}</summary>

        <fieldset className="style-group">
          <legend>Title</legend>
          <FontField id="title-font" value={st.titleFont} onChange={(v) => setStyle({ titleFont: v })} />
          <SizeField id="title-size" value={st.titleSize} min={12} max={96} onChange={(v) => setStyle({ titleSize: v })} />
          <ColorField id="title-color" label="Color" value={st.titleColor} onChange={(v) => setStyle({ titleColor: v })} />
          <AlignButtons label="Title alignment" value={st.titleAlign} onChange={(v) => setStyle({ titleAlign: v })} />
        </fieldset>

        <fieldset className="style-group">
          <legend>Bullets and text</legend>
          <FontField id="body-font" value={st.bodyFont} onChange={(v) => setStyle({ bodyFont: v })} />
          <SizeField id="body-size" value={st.bodySize} min={10} max={60} onChange={(v) => setStyle({ bodySize: v })} />
          <ColorField id="body-color" label="Color" value={st.bodyColor} onChange={(v) => setStyle({ bodyColor: v })} />
          <AlignButtons label="Text alignment" value={st.bodyAlign} onChange={(v) => setStyle({ bodyAlign: v })} />
          <div className="style-row">
            <label htmlFor="line-spacing">Line spacing</label>
            <select
              id="line-spacing"
              value={st.lineSpacing ?? ""}
              onChange={(e) => setStyle({ lineSpacing: e.target.value ? Number(e.target.value) : undefined })}
            >
              <option value="">Auto</option>
              {[1, 1.15, 1.5, 2, 2.5].map((v) => (
                <option key={v} value={v}>
                  {v}
                </option>
              ))}
            </select>
          </div>
        </fieldset>

        <fieldset className="style-group">
          <legend>Slide</legend>
          <ColorField id="slide-bg" label="Background" value={st.background} onChange={(v) => setStyle({ background: v })} />
        </fieldset>

        <div className="template-actions">
          {onApplyStyleAll && (
            <button type="button" className="btn small" onClick={() => onApplyStyleAll(slide.style)}>
              Apply to all slides
            </button>
          )}
          {hasStyle && (
            <button type="button" className="btn small ghost" onClick={() => onChange({ style: undefined })}>
              Clear style
            </button>
          )}
        </div>
      </details>

      {slide.layout === "image_left" && (
        <div className="field">
          <div className="label-row">
            <label htmlFor="image-keyword">Image keyword</label>
            <Count value={slide.image?.keyword.length ?? 0} max={LIMITS.imageKeyword} />
          </div>
          <input
            id="image-keyword"
            type="text"
            value={slide.image?.keyword ?? ""}
            maxLength={LIMITS.imageKeyword}
            onChange={(e) => onChange({ image: { ...slide.image, keyword: e.target.value } })}
          />
          <p className="hint">Real images arrive in a later week. For now the slide shows a placeholder box.</p>
        </div>
      )}

      <div className="field">
        <div className="label-row">
          <label htmlFor="notes">Speaker notes</label>
          <Count value={(slide.notes ?? "").length} max={LIMITS.notes} />
        </div>
        <textarea
          id="notes"
          rows={4}
          value={slide.notes ?? ""}
          maxLength={LIMITS.notes}
          onChange={(e) => onChange({ notes: e.target.value })}
        />
      </div>

      {slide.sourceChunks && slide.sourceChunks.length > 0 && (
        <SlideSources ids={slide.sourceChunks} sourceId={sourceId} />
      )}
    </div>
  );
}
