"use client";

import { useEffect, useRef } from "react";
import SlidePreview from "./SlidePreview";
import { LIMITS } from "@/lib/types";
import type { Deck } from "@/lib/types";

interface Props {
  deck: Deck;
  selected: number;
  onSelect: (index: number) => void;
  onMove: (index: number, delta: -1 | 1) => void;
  onDelete: (index: number) => void;
  onAdd: () => void;
  /** Real-design slide images (same order as deck.slides) when a template is in use. */
  previews?: string[] | null;
}

export default function SlideList({ deck, selected, onSelect, onMove, onDelete, onAdd, previews }: Props) {
  const total = deck.slides.length;
  const list = useRef<HTMLOListElement>(null);

  // Keep the selected slide visible (matters on phones, where the strip scrolls sideways).
  useEffect(() => {
    list.current?.querySelector('[data-active="true"]')?.scrollIntoView({ block: "nearest", inline: "nearest" });
  }, [selected]);

  return (
    <div className="film-wrap">
      <ol className="film" aria-label="Slides" ref={list}>
        {deck.slides.map((s, i) => (
          <li key={s.id} className="film-item" data-active={i === selected}>
            <button
              type="button"
              className="film-select"
              onClick={() => onSelect(i)}
              aria-label={`Slide ${i + 1}: ${s.title || "untitled"}`}
              aria-current={i === selected ? "true" : undefined}
            >
              <span className="film-num">{i + 1}</span>
              <span className="film-thumb">
                {previews?.[i] ? (
                  // eslint-disable-next-line @next/next/no-img-element
                  <img src={previews[i]} alt="" style={{ display: "block", width: "100%", height: "auto" }} />
                ) : (
                  <SlidePreview
                    slide={s}
                    deckTitle={deck.meta.title}
                    index={i}
                    total={total}
                    themeId={deck.meta.themeId}
                    deckFont={deck.meta.font}
                  />
                )}
              </span>
            </button>
            {i === selected && (
              <div className="film-actions">
                <button type="button" className="mini" onClick={() => onMove(i, -1)} disabled={i === 0}>
                  Move up
                </button>
                <button type="button" className="mini" onClick={() => onMove(i, 1)} disabled={i === total - 1}>
                  Move down
                </button>
                <button type="button" className="mini danger" onClick={() => onDelete(i)} disabled={total === 1}>
                  Delete
                </button>
              </div>
            )}
          </li>
        ))}
      </ol>
      <button type="button" className="btn add" onClick={onAdd} disabled={total >= LIMITS.maxSlides}>
        Add slide
      </button>
      {total >= LIMITS.maxSlides && <p className="hint">A deck can have at most {LIMITS.maxSlides} slides.</p>}
    </div>
  );
}
