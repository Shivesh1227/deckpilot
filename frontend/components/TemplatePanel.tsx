"use client";

import { useRef } from "react";
import { LAYOUTS } from "@/lib/types";
import type { TemplateInfo } from "@/lib/types";

interface Props {
  template: File | null;
  info: TemplateInfo | null;
  checking: boolean;
  themeLabel: string;
  mode: "template" | "edit" | null;
  importing: boolean;
  onPick: (file: File | null) => boolean;
  onCheck: () => void;
  onUseAsTemplate: () => void;
  onEditExisting: () => void;
}

export default function TemplatePanel({
  template,
  info,
  checking,
  themeLabel,
  mode,
  importing,
  onPick,
  onCheck,
  onUseAsTemplate,
  onEditExisting,
}: Props) {
  const input = useRef<HTMLInputElement>(null);

  const clear = () => {
    if (input.current) input.current.value = "";
    onPick(null);
  };

  return (
    <details className="template">
      <summary>
        <span className="template-label">Design</span>
        <span className="template-value">
          {template
            ? `${mode === "edit" ? "Editing" : "Your template"}: ${template.name}`
            : `Built-in ${themeLabel} theme`}
        </span>
      </summary>
      <div className="template-body">
        <p className="hint">
          Upload a .pptx and the downloaded deck uses its fonts, colors and layouts. The preview on this page always shows the
          built-in theme, so it is only a rough guide when you use your own template.
        </p>
        <div className="template-actions">
          <input
            ref={input}
            type="file"
            accept=".pptx"
            aria-label="Template file"
            onChange={(e) => {
              if (!onPick(e.target.files?.[0] ?? null)) e.target.value = "";
            }}
          />
          {template && (
            <>
              <button type="button" className="btn small" onClick={onCheck} disabled={checking}>
                {checking ? "Checking" : "Check layouts"}
              </button>
              <button type="button" className="btn small ghost" onClick={clear}>
                Use built-in theme
              </button>
            </>
          )}
        </div>

        {template && mode === null && (
          <div className="template-choice" role="group" aria-label="What do you want to do with this file?">
            <p>
              <strong>{template.name}</strong> is ready. What do you want to do with it?
            </p>
            <div className="template-actions">
              <button type="button" className="btn small" onClick={onUseAsTemplate} disabled={importing}>
                Make a new deck from this template
              </button>
              <button type="button" className="btn small" onClick={onEditExisting} disabled={importing}>
                {importing ? "Reading slides" : "Edit this presentation"}
              </button>
            </div>
            <p className="hint">
              Editing imports the text (titles, bullets, notes). Images, tables and charts are not imported. The download
              keeps the design of your file.
            </p>
          </div>
        )}

        {info && template && (
          <div className="template-info">
            <p>
              {info.layouts.length} layouts found, slide size {info.slideSizePt.width} x {info.slideSizePt.height} pt.
              {info.existingSlides > 0 && ` ${info.existingSlides} sample slide(s) in the template will be removed.`}
            </p>
            <table>
              <thead>
                <tr>
                  <th scope="col">Our layout</th>
                  <th scope="col">Template layout used</th>
                </tr>
              </thead>
              <tbody>
                {Object.entries(info.mapping).map(([ours, theirs]) => (
                  <tr key={ours}>
                    <td>{LAYOUTS.find((l) => l.id === ours)?.label ?? ours}</td>
                    <td>{theirs}</td>
                  </tr>
                ))}
              </tbody>
            </table>
            <p className="hint">&ldquo;fallback&rdquo; means the template has no exact match, so the result may look different.</p>
          </div>
        )}
      </div>
    </details>
  );
}
