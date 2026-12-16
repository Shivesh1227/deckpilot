"use client";

import { useCallback, useEffect, useState } from "react";
import ChatPanel from "@/components/ChatPanel";
import SlideEditor from "@/components/SlideEditor";
import SlideList from "@/components/SlideList";
import SlidePreview from "@/components/SlidePreview";
import TemplatePanel from "@/components/TemplatePanel";
import AdminPanel from "@/components/AdminPanel";
import AuthScreen from "@/components/AuthScreen";
import {
  ApiError,
  deleteWorkspaceTemplate,
  fetchSample,
  getToken,
  getWorkspace,
  importDeck,
  inspectTemplate,
  loadWorkspaceTemplate,
  logout,
  me,
  onUnauthorized,
  previewWithTemplate,
  renderDeck,
  saveWorkspace,
  saveWorkspaceTemplate,
  setToken,
} from "@/lib/api";
import type { User } from "@/lib/api";
import { localProblems, newSlide, starterDeck, toPayload } from "@/lib/deck";
import { THEMES, themeById } from "@/lib/themes";
import { FONTS, LIMITS, TONES } from "@/lib/types";
import type { Deck, DeckMeta, Slide, SourceInfo, TemplateInfo, Tone } from "@/lib/types";

const STORAGE_KEY = "deckpilot.deck.v1";

interface Problem {
  title: string;
  details: string[];
}

const ERROR_TITLES: Record<string, string> = {
  network: "Backend not reachable",
  invalid_deck: "The backend rejected this deck",
  invalid_template: "That template cannot be used",
  invalid_json: "The deck could not be read",
  file_too_large: "The template file is too large",
  missing_field: "A required field is missing",
};

function toProblem(e: unknown): Problem {
  if (e instanceof ApiError) {
    return { title: ERROR_TITLES[e.code] ?? "Something went wrong", details: e.details };
  }
  return { title: "Something went wrong", details: [e instanceof Error ? e.message : String(e)] };
}

/** Login gate: shows the auth screen until there is a valid session, then the editor. */
export default function Home() {
  const [user, setUser] = useState<User | null>(null);
  const [checking, setChecking] = useState(true);
  const [notice, setNotice] = useState("");
  const [adminOpen, setAdminOpen] = useState(false);

  useEffect(() => {
    onUnauthorized(() => {
      setToken(null);
      setUser(null);
      setAdminOpen(false);
      setNotice("Your session has expired. Please log in again.");
    });
    if (!getToken()) {
      setChecking(false);
    } else {
      me()
        .then(setUser)
        .catch((e) => {
          if (e instanceof ApiError && e.code === "network") setNotice(e.details.join(" "));
        })
        .finally(() => setChecking(false));
    }
    return () => onUnauthorized(null);
  }, []);

  if (checking) {
    return (
      <div className="auth">
        <p className="hint">Loading...</p>
      </div>
    );
  }
  if (!user) {
    return (
      <AuthScreen
        notice={notice}
        onDone={(u) => {
          setNotice("");
          setUser(u);
        }}
      />
    );
  }
  return (
    <>
      <Editor
        key={user.id}
        user={user}
        onOpenAdmin={() => setAdminOpen(true)}
        onLogout={async () => {
          await logout().catch(() => undefined);
          setAdminOpen(false);
          setUser(null);
        }}
      />
      {adminOpen && user.admin && <AdminPanel onClose={() => setAdminOpen(false)} />}
    </>
  );
}

interface EditorProps {
  user: User;
  onLogout: () => void;
  onOpenAdmin: () => void;
}

function Editor({ user, onLogout, onOpenAdmin }: EditorProps) {
  const [deck, setDeck] = useState<Deck>(starterDeck);
  const [selected, setSelected] = useState(0);
  const [template, setTemplate] = useState<File | null>(null);
  const [info, setInfo] = useState<TemplateInfo | null>(null);
  const [mode, setMode] = useState<"template" | "edit" | null>(null);
  const [busy, setBusy] = useState<null | "download" | "sample" | "check" | "import">(null);
  const [problem, setProblem] = useState<Problem | null>(null);
  const [status, setStatus] = useState("");
  const [hydrated, setHydrated] = useState(false);
  const [saveState, setSaveState] = useState<"saved" | "saving" | "error">("saved");
  const localKey = `${STORAGE_KEY}:${user.id}`;

  // Restore the saved work from the account (deck, mode and uploaded .pptx); fall back to this browser's copy.
  useEffect(() => {
    let cancelled = false;
    const fromBrowser = () => {
      try {
        const raw = window.localStorage.getItem(localKey) ?? window.localStorage.getItem(STORAGE_KEY);
        const saved = raw ? (JSON.parse(raw) as Deck) : null;
        if (saved?.slides?.length) setDeck(saved);
      } catch {
        /* storage blocked or corrupt: keep the starter deck */
      }
    };
    (async () => {
      try {
        const ws = await getWorkspace();
        if (cancelled) return;
        if (ws?.deck?.slides?.length) setDeck(ws.deck);
        else fromBrowser();
        if (ws?.hasTemplate && ws.templateName) {
          const file = await loadWorkspaceTemplate(ws.templateName);
          if (cancelled) return;
          setTemplate(file);
          setMode(ws.mode);
        }
      } catch {
        if (cancelled) return;
        fromBrowser();
        setProblem({
          title: "Could not load your saved work",
          details: ["Showing the copy saved in this browser. Changes are saved again once the server is reachable."],
        });
      }
      setHydrated(true);
    })();
    return () => {
      cancelled = true;
    };
  }, [localKey]);

  // Save to the account (debounced) and to this browser as a backup.
  useEffect(() => {
    if (!hydrated) return;
    try {
      window.localStorage.setItem(localKey, JSON.stringify(deck));
    } catch {
      /* ignore */
    }
    setSaveState("saving");
    const timer = window.setTimeout(() => {
      saveWorkspace(deck, mode)
        .then(() => setSaveState("saved"))
        .catch(() => setSaveState("error"));
    }, 1000);
    return () => window.clearTimeout(timer);
  }, [deck, mode, hydrated, localKey]);

  // Real-design preview: when a template is in use, render on the server (debounced) and show slide images.
  const [previews, setPreviews] = useState<string[] | null>(null);
  const [previewState, setPreviewState] = useState<"idle" | "loading" | "error">("idle");
  const [previewError, setPreviewError] = useState("");

  useEffect(() => {
    if (!template || mode === null) {
      setPreviews(null);
      setPreviewState("idle");
      return;
    }
    if (localProblems(deck).length > 0) return; // invalid deck: keep the last good preview
    const ctrl = new AbortController();
    const timer = window.setTimeout(async () => {
      setPreviewState("loading");
      try {
        setPreviews(await previewWithTemplate(toPayload(deck), template, mode === "edit", ctrl.signal));
        setPreviewState("idle");
      } catch (e) {
        if (ctrl.signal.aborted) return;
        setPreviewState("error");
        setPreviewError(toProblem(e).details.join(" "));
      }
    }, 1200);
    return () => {
      window.clearTimeout(timer);
      ctrl.abort();
    };
  }, [deck, template, mode]);

  const slide = deck.slides[Math.min(selected, deck.slides.length - 1)];
  const slideIndex = deck.slides.indexOf(slide);
  const theme = themeById(deck.meta.themeId);

  const [panel, setPanel] = useState<"slide" | "ai">("slide");
  const [source, setSource] = useState<SourceInfo | null>(null);

  const replaceDeck = (next: Deck) => {
    setDeck(next);
    setSelected((i) => Math.min(i, next.slides.length - 1));
    setProblem(null);
  };

  const updateMeta = (patch: Partial<DeckMeta>) => setDeck((d) => ({ ...d, meta: { ...d.meta, ...patch } }));

  const updateSlide = (patch: Partial<Slide>) =>
    setDeck((d) => ({ ...d, slides: d.slides.map((s, i) => (i === slideIndex ? { ...s, ...patch } : s)) }));

  const addSlide = () => {
    if (deck.slides.length >= LIMITS.maxSlides) return;
    const at = slideIndex + 1;
    setDeck((d) => {
      const slides = [...d.slides];
      slides.splice(at, 0, newSlide());
      return { ...d, slides };
    });
    setSelected(at);
  };

  const deleteSlide = (i: number) => {
    if (deck.slides.length <= 1) return;
    setDeck((d) => ({ ...d, slides: d.slides.filter((_, j) => j !== i) }));
    setSelected(Math.max(0, i - 1));
  };

  const moveSlide = (i: number, delta: -1 | 1) => {
    const j = i + delta;
    if (j < 0 || j >= deck.slides.length) return;
    setDeck((d) => {
      const slides = [...d.slides];
      [slides[i], slides[j]] = [slides[j], slides[i]];
      return { ...d, slides };
    });
    setSelected(j);
  };

  /** Back to the built-in theme: a new or sample deck must not stay inside an uploaded file's design. */
  const clearTemplate = () => {
    if (template) deleteWorkspaceTemplate().catch(() => undefined);
    setTemplate(null);
    setInfo(null);
    setMode(null);
    setPreviews(null);
  };

  const reset = () => {
    if (!window.confirm("Replace the current deck with the starter deck? Your edits will be lost.")) return;
    clearTemplate();
    setDeck(starterDeck());
    setSelected(0);
    setProblem(null);
    setStatus("Started a new deck.");
  };

  const loadSample = async () => {
    if (
      !window.confirm(
        "Replace the current deck with the sample deck? Your edits will be lost" +
          (template ? " and your uploaded file is removed from the editor." : "."),
      )
    )
      return;
    setBusy("sample");
    setProblem(null);
    try {
      const sample = await fetchSample();
      clearTemplate();
      setDeck(sample);
      setSelected(0);
      setStatus("Loaded the sample deck.");
    } catch (e) {
      setProblem(toProblem(e));
    } finally {
      setBusy(null);
    }
  };

  /** Returns false when the file was refused, so the file input can reset itself. */
  const pickTemplate = (file: File | null): boolean => {
    setInfo(null);
    setMode(null);
    if (file && file.size > LIMITS.maxTemplateMb * 1024 * 1024) {
      const mb = (file.size / (1024 * 1024)).toFixed(1);
      setTemplate(null);
      setProblem({
        title: "That template is too large",
        details: [
          `${file.name} is ${mb} MB and the limit is ${LIMITS.maxTemplateMb} MB.`,
          "Compress or remove big images and videos from the template, save it as .pptx, and try again.",
        ],
      });
      return false;
    }
    setTemplate(file);
    setProblem(null);
    // Keep the uploaded file in the account so a reload restores it.
    (file ? saveWorkspaceTemplate(file) : deleteWorkspaceTemplate()).catch(() =>
      setProblem({
        title: "Your file was not saved to your account",
        details: ["It works for now, but after a reload you may need to upload it again."],
      }),
    );
    return true;
  };

  const useAsTemplate = () => {
    if (!window.confirm("Start a new deck with this template? Your current deck will be replaced.")) return;
    setDeck(starterDeck());
    setSelected(0);
    setMode("template");
    setProblem(null);
    setStatus("Started a new deck using your template.");
  };

  const editExisting = async () => {
    if (!template) return;
    if (!window.confirm("Open this presentation for editing? Your current deck will be replaced.")) return;
    setBusy("import");
    setProblem(null);
    try {
      const { deck: imported } = await importDeck(template);
      // Keep the theme the user picked; the import only brings in content.
      setDeck({ ...imported, meta: { ...imported.meta, themeId: deck.meta.themeId } });
      setSelected(0);
      setMode("edit");
      setStatus(`Opened ${template.name} for editing.`);
    } catch (e) {
      setProblem(toProblem(e));
    } finally {
      setBusy(null);
    }
  };

  const checkTemplate = useCallback(async () => {
    if (!template) return;
    setBusy("check");
    setProblem(null);
    try {
      setInfo(await inspectTemplate(template));
    } catch (e) {
      setInfo(null);
      setProblem(toProblem(e));
    } finally {
      setBusy(null);
    }
  }, [template]);

  const download = async () => {
    const local = localProblems(deck);
    if (local.length > 0) {
      setProblem({ title: "Fix these before downloading", details: local });
      return;
    }
    setBusy("download");
    setProblem(null);
    try {
      const { blob, filename } = await renderDeck(toPayload(deck), template, mode === "edit");
      const url = URL.createObjectURL(blob);
      const a = document.createElement("a");
      a.href = url;
      a.download = filename;
      document.body.appendChild(a);
      a.click();
      a.remove();
      URL.revokeObjectURL(url);
      setStatus(`Downloaded ${filename}.`);
    } catch (e) {
      setProblem(toProblem(e));
    } finally {
      setBusy(null);
    }
  };

  return (
    <div className="app">
      <header className="topbar">
        <div className="brand">
          <span className="brand-mark" aria-hidden="true">
            ST
          </span>
          <span className="brand-text">
            <span className="brand-name">DeckPilot</span>
            <span className="brand-by">by Shivesh Tripathi</span>
          </span>
        </div>
        <div className="deck-title-wrap">
          <label htmlFor="deck-title" className="sr-only">
            Deck title
          </label>
          <input
            id="deck-title"
            className="deck-title"
            type="text"
            value={deck.meta.title}
            maxLength={LIMITS.deckTitle}
            placeholder="Untitled deck"
            onChange={(e) => updateMeta({ title: e.target.value })}
          />
        </div>
        <div className="top-field">
          <label htmlFor="theme">Theme</label>
          <select id="theme" value={deck.meta.themeId} onChange={(e) => updateMeta({ themeId: e.target.value })}>
            {THEMES.map((t) => (
              <option key={t.id} value={t.id}>
                {t.label}
              </option>
            ))}
          </select>
        </div>
        <div className="top-actions">
          <button type="button" className="btn on-dark" onClick={loadSample} disabled={busy !== null}>
            {busy === "sample" ? "Loading" : "Load sample"}
          </button>
          <button type="button" className="btn on-dark" onClick={reset} disabled={busy !== null}>
            New deck
          </button>
          <button type="button" className="btn primary" onClick={download} disabled={busy !== null}>
            {busy === "download" ? "Building the file" : "Download .pptx"}
          </button>
        </div>
        <div className="user-menu">
          <span className="save-state" data-state={saveState} aria-live="polite">
            {saveState === "saving" ? "Saving..." : saveState === "error" ? "Not saved" : "Saved"}
          </span>
          <span className="user-email" title={user.email}>
            {user.email}
          </span>
          {user.admin && (
            <button type="button" className="btn on-dark small" onClick={onOpenAdmin}>
              Admin
            </button>
          )}
          <button type="button" className="btn on-dark small" onClick={onLogout}>
            Log out
          </button>
        </div>
      </header>

      <TemplatePanel
        template={template}
        info={info}
        checking={busy === "check"}
        themeLabel={theme.label}
        mode={mode}
        importing={busy === "import"}
        onPick={pickTemplate}
        onCheck={checkTemplate}
        onUseAsTemplate={useAsTemplate}
        onEditExisting={editExisting}
      />

      {problem && (
        <div className="banner" role="alert">
          <div>
            <strong>{problem.title}</strong>
            <ul>
              {problem.details.map((d, i) => (
                <li key={i}>{d}</li>
              ))}
            </ul>
          </div>
          <button type="button" className="mini" onClick={() => setProblem(null)}>
            Dismiss
          </button>
        </div>
      )}

      <main className="workspace">
        <aside className="filmstrip" aria-label="Slide list">
          <SlideList
            deck={deck}
            selected={slideIndex}
            onSelect={setSelected}
            onMove={moveSlide}
            onDelete={deleteSlide}
            onAdd={addSlide}
            previews={template && mode !== null ? previews : null}
          />
        </aside>

        <section className="stage" aria-label="Slide preview">
          <div className="stage-slide">
            {template && mode !== null && previews?.[slideIndex] ? (
              // eslint-disable-next-line @next/next/no-img-element
              <img
                src={previews[slideIndex]}
                alt={`Slide ${slideIndex + 1} rendered with ${template.name}`}
                style={{ display: "block", width: "100%", height: "auto", opacity: previewState === "loading" ? 0.6 : 1 }}
              />
            ) : (
              <SlidePreview
                slide={slide}
                deckTitle={deck.meta.title}
                index={slideIndex}
                total={deck.slides.length}
                themeId={deck.meta.themeId}
                deckFont={deck.meta.font}
              />
            )}
          </div>
          {template && mode !== null && (
            <p className="hint" aria-live="polite">
              {previewState === "loading"
                ? "Updating the real preview from your template..."
                : previewState === "error"
                  ? `Real preview unavailable: ${previewError} Showing the built-in theme instead.`
                  : previews
                    ? `Real preview from ${template.name}.`
                    : "Building the real preview..."}
            </p>
          )}
          {slide.notes?.trim() && (
            <div className="stage-notes">
              <h2>Speaker notes</h2>
              <p>{slide.notes}</p>
            </div>
          )}
        </section>

        <section className="inspector" aria-label="Edit slide">
          <div className="tabs" role="tablist" aria-label="Side panel">
            <button
              type="button"
              role="tab"
              id="tab-slide"
              aria-controls="panel-slide"
              aria-selected={panel === "slide"}
              className="tab"
              onClick={() => setPanel("slide")}
            >
              Slide
            </button>
            <button
              type="button"
              role="tab"
              id="tab-ai"
              aria-controls="panel-ai"
              aria-selected={panel === "ai"}
              className="tab"
              onClick={() => setPanel("ai")}
            >
              AI chat
            </button>
          </div>
          {/* Chat stays mounted so the conversation survives switching tabs. */}
          <div id="panel-ai" role="tabpanel" aria-labelledby="tab-ai" hidden={panel !== "ai"}>
            <ChatPanel
              deck={deck}
              editingUpload={mode === "edit"}
              onReplace={replaceDeck}
              source={source}
              onSource={setSource}
            />
          </div>
          <div id="panel-slide" role="tabpanel" aria-labelledby="tab-slide" hidden={panel !== "slide"}>
          <SlideEditor
            key={slide.id}
            slide={slide}
            index={slideIndex}
            onChange={updateSlide}
            onApplyStyleAll={(style) => {
              setDeck((d) => ({ ...d, slides: d.slides.map((s) => ({ ...s, style: style ? { ...style } : undefined })) }));
              setStatus("Applied this slide's text style to all slides.");
            }}
            sourceId={source?.id ?? null}
          />
          <details className="deck-settings">
            <summary>Deck settings</summary>
            <div className="field">
              <label htmlFor="deck-font">Font for the whole deck</label>
              <select
                id="deck-font"
                value={deck.meta.font ?? ""}
                onChange={(e) => updateMeta({ font: e.target.value || undefined })}
              >
                <option value="">Theme font</option>
                {FONTS.map((f) => (
                  <option key={f} value={f} style={{ fontFamily: f }}>
                    {f}
                  </option>
                ))}
              </select>
              <p className="hint">A font picked in a slide&apos;s Text style wins over this one.</p>
            </div>
            <div className="field">
              <label htmlFor="language">Language</label>
              <select
                id="language"
                value={deck.meta.language}
                onChange={(e) => updateMeta({ language: e.target.value as DeckMeta["language"] })}
              >
                <option value="en">English</option>
                <option value="hi">Hindi</option>
              </select>
            </div>
            <div className="field">
              <label htmlFor="tone">Tone</label>
              <select id="tone" value={deck.meta.tone} onChange={(e) => updateMeta({ tone: e.target.value as Tone })}>
                {TONES.map((t) => (
                  <option key={t.id} value={t.id}>
                    {t.label}
                  </option>
                ))}
              </select>
              <p className="hint">Language and tone start to matter once the AI writes slides for you.</p>
            </div>
            <div className="field">
              <label htmlFor="audience">Audience</label>
              <input
                id="audience"
                type="text"
                value={deck.meta.audience ?? ""}
                maxLength={100}
                onChange={(e) => updateMeta({ audience: e.target.value })}
              />
            </div>
          </details>
          </div>
        </section>
      </main>

      <footer className="credit">
        <span className="brand-mark small" aria-hidden="true">
          ST
        </span>
        <span>
          Crafted by <strong>Shivesh Tripathi</strong> (ST) &middot; &copy; {new Date().getFullYear()} DeckPilot
        </span>
      </footer>

      <p className="sr-only" role="status" aria-live="polite">
        {status}
      </p>
    </div>
  );
}
