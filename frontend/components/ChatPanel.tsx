"use client";

import { useEffect, useRef, useState } from "react";
import { ApiError, aiChat, aiStatus, aiUsage, uploadSource } from "@/lib/api";
import type { AiUsage, ChatTurn } from "@/lib/api";
import { toPayload } from "@/lib/deck";
import type { Deck, SourceInfo } from "@/lib/types";

interface Props {
  deck: Deck;
  editingUpload: boolean;
  /** Replace the whole deck (apply a proposal, or undo it). */
  onReplace: (deck: Deck) => void;
  /** Attached source document, if any. */
  source: SourceInfo | null;
  onSource: (source: SourceInfo | null) => void;
}

interface Message {
  role: "user" | "assistant";
  content: string;
  error?: boolean;
  proposal?: Deck;
  /** Deck before the proposal was applied, so it can be undone. */
  before?: Deck;
  state?: "pending" | "applied" | "undone";
  changes?: string[];
  partialSource?: boolean;
  /** Data URLs of images attached to a user message, for display. */
  images?: string[];
}

interface PendingImage {
  mimeType: string;
  data: string;
  url: string;
}

const MAX_IMAGES = 4;
const MAX_CHARS = 20_000;

/** Downscales to at most 1600 px on the long side and re-encodes as JPEG, so uploads stay small. */
async function prepareImage(file: File): Promise<PendingImage> {
  let bitmap: ImageBitmap;
  try {
    bitmap = await createImageBitmap(file);
  } catch {
    throw new Error(`${file.name} could not be read. Use a JPG, PNG or WEBP image.`);
  }
  const scale = Math.min(1, 1600 / Math.max(bitmap.width, bitmap.height));
  const canvas = document.createElement("canvas");
  canvas.width = Math.round(bitmap.width * scale);
  canvas.height = Math.round(bitmap.height * scale);
  const ctx = canvas.getContext("2d");
  if (!ctx) throw new Error("Your browser cannot process images.");
  ctx.fillStyle = "#ffffff"; // transparent PNGs get a white background instead of black
  ctx.fillRect(0, 0, canvas.width, canvas.height);
  ctx.drawImage(bitmap, 0, 0, canvas.width, canvas.height);
  bitmap.close();
  const url = canvas.toDataURL("image/jpeg", 0.85);
  return { mimeType: "image/jpeg", data: url.slice(url.indexOf(",") + 1), url };
}

const SUGGESTIONS = [
  "Make a 7-slide deck about ",
  "Shorten every bullet to under 10 words",
  "Add speaker notes to all slides",
  "Translate the deck to Hindi",
];

const SOURCE_SUGGESTIONS = [
  "Make a 10-slide deck from this document",
  "Make a 5-slide summary of this document for managers",
  "Make a deck from this document in Hindi",
  "What are the main points of this document?",
];

/** Human-readable list of what a proposal changes compared to the current deck. */
function describeChanges(from: Deck, to: Deck): string[] {
  const out: string[] = [];
  if (from.meta.title !== to.meta.title) out.push(`Deck title: "${to.meta.title}"`);
  if (from.meta.language !== to.meta.language) out.push(`Language: ${to.meta.language === "hi" ? "Hindi" : "English"}`);
  if ((from.meta.font ?? "") !== (to.meta.font ?? "")) out.push(`Deck font: ${to.meta.font ?? "theme font"}`);
  const before = new Map(from.slides.map((s) => [s.id, s]));
  const after = new Set(to.slides.map((s) => s.id));
  to.slides.forEach((s, i) => {
    const old = before.get(s.id);
    if (!old) {
      out.push(`Slide ${i + 1} added: ${s.title}`);
    } else if (
      old.title !== s.title ||
      old.layout !== s.layout ||
      (old.notes ?? "") !== (s.notes ?? "") ||
      JSON.stringify(old.style ?? {}) !== JSON.stringify(s.style ?? {}) ||
      JSON.stringify(old.bullets.filter((b) => b.trim())) !== JSON.stringify(s.bullets)
    ) {
      out.push(`Slide ${i + 1} changed: ${s.title}`);
    }
  });
  from.slides.forEach((s) => {
    if (!after.has(s.id)) out.push(`Removed: ${s.title}`);
  });
  const keptOrder = to.slides.filter((s) => before.has(s.id)).map((s) => s.id);
  const oldOrder = from.slides.filter((s) => after.has(s.id)).map((s) => s.id);
  if (keptOrder.join() !== oldOrder.join()) out.push("Slides reordered");
  return out.length ? out : ["No visible changes"];
}

function errorText(e: unknown): string {
  if (e instanceof ApiError) return e.details.join(" ");
  return e instanceof Error ? e.message : String(e);
}

function clock(iso: string): string {
  const d = new Date(iso);
  return Number.isNaN(d.getTime()) ? "" : d.toLocaleTimeString([], { hour: "numeric", minute: "2-digit" });
}

/** "Left today" strip: the user's own messages, and for the admin the shared quota of each AI service. */
function UsageBar({ usage }: { usage: AiUsage | null }) {
  if (!usage) return null;
  const you = usage.you;
  return (
    <div className="usage" aria-live="polite">
      {you.unlimited ? (
        <span>Your AI messages: unlimited (admin)</span>
      ) : (
        <span data-low={(you.dayLeft ?? 1) <= Math.ceil((you.dayLimit ?? 0) * 0.1)}>
          <strong>{you.dayLeft}</strong> of {you.dayLimit} AI messages left today
          {you.resetsAt ? ` (resets at ${clock(you.resetsAt)})` : ""}
        </span>
      )}
      {usage.providers?.map((p) => (
        <span key={p.name} data-low={p.left <= Math.ceil(p.limit * 0.1)} title="An estimate from the requests this server sent. Google and Groq do not report the exact quota.">
          {p.name}: ~<strong>{p.left}</strong> of {p.limit} left today (resets at {clock(p.resetsAt)})
        </span>
      ))}
    </div>
  );
}

export default function ChatPanel({ deck, editingUpload, onReplace, source, onSource }: Props) {
  const [usage, setUsage] = useState<AiUsage | null>(null);
  const refreshUsage = () => {
    aiUsage()
      .then(setUsage)
      .catch(() => undefined);
  };
  useEffect(refreshUsage, []);

  const [pasting, setPasting] = useState(false);
  const [pasteText, setPasteText] = useState("");
  const [attaching, setAttaching] = useState(false);
  const [sourceError, setSourceError] = useState("");
  const fileInput = useRef<HTMLInputElement>(null);

  const attach = async (input: { file: File } | { text: string }) => {
    if ("file" in input && input.file.size > 15 * 1024 * 1024) {
      setSourceError(`${input.file.name} is larger than 15 MB.`);
      return;
    }
    setAttaching(true);
    setSourceError("");
    try {
      onSource(await uploadSource(input));
      setPasting(false);
      setPasteText("");
    } catch (e) {
      setSourceError(errorText(e));
    } finally {
      setAttaching(false);
    }
  };

  const [pending, setPending] = useState<PendingImage[]>([]);
  const [adding, setAdding] = useState(false);
  const [imageError, setImageError] = useState("");
  const imageInput = useRef<HTMLInputElement>(null);

  const addImages = async (files: File[]) => {
    const list = files.filter((f) => f.type.startsWith("image/"));
    if (list.length === 0) return;
    const room = MAX_IMAGES - pending.length;
    if (room <= 0) {
      setImageError(`You can attach at most ${MAX_IMAGES} images to one message.`);
      return;
    }
    setAdding(true);
    setImageError(list.length > room ? `Only ${MAX_IMAGES} images per message; the rest were skipped.` : "");
    try {
      const ready: PendingImage[] = [];
      for (const f of list.slice(0, room)) {
        if (f.size > 20 * 1024 * 1024) throw new Error(`${f.name} is larger than 20 MB.`);
        ready.push(await prepareImage(f));
      }
      setPending((p) => [...p, ...ready].slice(0, MAX_IMAGES));
    } catch (e) {
      setImageError(e instanceof Error ? e.message : String(e));
    } finally {
      setAdding(false);
    }
  };

  const [messages, setMessages] = useState<Message[]>([]);
  const [input, setInput] = useState("");
  const [sending, setSending] = useState(false);
  const [enabled, setEnabled] = useState<boolean | null>(null);
  const abort = useRef<AbortController | null>(null);
  const end = useRef<HTMLDivElement>(null);
  const box = useRef<HTMLTextAreaElement>(null);

  useEffect(() => {
    aiStatus()
      .then((s) => setEnabled(s.enabled))
      .catch(() => setEnabled(null));
    return () => abort.current?.abort();
  }, []);

  useEffect(() => {
    end.current?.scrollIntoView({ block: "nearest" });
  }, [messages, sending]);

  const send = async (text: string) => {
    const content = text.trim();
    if ((!content && pending.length === 0) || sending || adding) return;
    const images = pending;
    // Only the new message carries image data; older images are mentioned so the AI keeps the context.
    const history: ChatTurn[] = [
      ...messages
        .filter((m) => !m.error)
        .map((m) => ({
          role: m.role,
          content: m.images?.length ? `${m.content}\n[${m.images.length} image(s) were attached to this message]` : m.content,
        })),
      { role: "user", content, images: images.map(({ mimeType, data }) => ({ mimeType, data })) },
    ];
    setMessages((ms) => [...ms, { role: "user", content, images: images.map((i) => i.url) }]);
    setInput("");
    setPending([]);
    setImageError("");
    setSending(true);
    const ctrl = new AbortController();
    abort.current = ctrl;
    const base = deck;
    try {
      const res = await aiChat(toPayload(base), history, editingUpload, source?.id ?? null, ctrl.signal);
      setMessages((ms) => [
        ...ms,
        res.deck
          ? {
              role: "assistant",
              content: res.reply,
              proposal: res.deck,
              state: "pending",
              changes: describeChanges(toPayload(base), res.deck),
              partialSource: res.partialSource,
            }
          : { role: "assistant", content: res.reply, partialSource: res.partialSource },
      ]);
    } catch (e) {
      if (e instanceof ApiError && e.code === "source_expired") onSource(null);
      if (!ctrl.signal.aborted) setMessages((ms) => [...ms, { role: "assistant", content: errorText(e), error: true }]);
    } finally {
      setSending(false);
      refreshUsage();
      box.current?.focus();
    }
  };

  const apply = (i: number) => {
    const m = messages[i];
    if (!m.proposal) return;
    setMessages((ms) => ms.map((x, j) => (j === i ? { ...x, state: "applied", before: deck } : x)));
    onReplace(m.proposal);
  };

  const undo = (i: number) => {
    const m = messages[i];
    if (!m.before) return;
    setMessages((ms) => ms.map((x, j) => (j === i ? { ...x, state: "undone" } : x)));
    onReplace(m.before);
  };

  return (
    <div className="chat">
      {enabled === false && (
        <p className="hint warn">
          AI is not set up on the server yet. Add GEMINI_API_KEY to backend/.env and restart the backend.
        </p>
      )}

      <UsageBar usage={usage} />

      <div className="chat-source">
        {source ? (
          <div className="source-chip">
            <div>
              <strong>{source.name}</strong>
              <span className="hint">
                {source.words.toLocaleString()} words, {source.chunks} passages. The AI builds slides from this document.
              </span>
            </div>
            <button type="button" className="mini" onClick={() => onSource(null)} disabled={sending}>
              Remove
            </button>
          </div>
        ) : pasting ? (
          <div className="source-paste">
            <label htmlFor="source-text">Paste your content</label>
            <textarea
              id="source-text"
              rows={8}
              value={pasteText}
              maxLength={1_500_000}
              placeholder="Paste an article, report, notes or any long text here"
              onChange={(e) => setPasteText(e.target.value)}
            />
            <div className="chat-actions">
              <span className="hint">{pasteText.length.toLocaleString()} characters</span>
              <button type="button" className="mini" onClick={() => setPasting(false)}>
                Cancel
              </button>
              <button
                type="button"
                className="btn small primary"
                disabled={attaching || pasteText.trim().length < 50}
                onClick={() => attach({ text: pasteText })}
              >
                {attaching ? "Reading" : "Use this text"}
              </button>
            </div>
          </div>
        ) : (
          <div className="source-actions">
            <span className="hint">Have a long document? Attach it and ask for a deck from it.</span>
            <div className="template-actions">
              <button type="button" className="btn small" onClick={() => fileInput.current?.click()} disabled={attaching}>
                {attaching ? "Reading the file" : "Attach file"}
              </button>
              <button type="button" className="btn small" onClick={() => setPasting(true)} disabled={attaching}>
                Paste text
              </button>
            </div>
            <input
              ref={fileInput}
              type="file"
              accept=".pdf,.docx,.txt,.md,.markdown"
              aria-label="Source document"
              hidden
              onChange={(e) => {
                const f = e.target.files?.[0];
                e.target.value = "";
                if (f) attach({ file: f });
              }}
            />
            <span className="hint">PDF, DOCX, TXT or MD, up to 15 MB.</span>
          </div>
        )}
        {sourceError && <p className="hint warn">{sourceError}</p>}
      </div>

      <div className="chat-log" aria-live="polite">
        {messages.length === 0 && (
          <div className="chat-empty">
            <p>
              Ask for a new deck on any topic, or for changes to this one. You see every change before it is applied.
            </p>
            <div className="chat-suggestions">
              {(source ? SOURCE_SUGGESTIONS : SUGGESTIONS).map((s) => (
                <button
                  key={s}
                  type="button"
                  className="mini"
                  onClick={() => {
                    setInput(s);
                    box.current?.focus();
                  }}
                >
                  {s.trim()}
                  {s.endsWith(" ") ? "..." : ""}
                </button>
              ))}
            </div>
          </div>
        )}

        {messages.map((m, i) => (
          <div key={i} className={`chat-msg ${m.role}${m.error ? " error" : ""}`}>
            {m.images && m.images.length > 0 && (
              <div className="chat-images">
                {m.images.map((src, k) => (
                  // eslint-disable-next-line @next/next/no-img-element
                  <img key={k} src={src} alt={`Attached image ${k + 1}`} />
                ))}
              </div>
            )}
            {m.content && <p>{m.content}</p>}
            {m.partialSource && (
              <p className="hint">
                The document is long, so the AI read the most relevant parts plus a spread of passages from the whole
                document.
              </p>
            )}
            {m.proposal && (
              <div className="chat-proposal">
                <ul>
                  {m.changes?.map((c, k) => (
                    <li key={k}>{c}</li>
                  ))}
                </ul>
                {m.state === "pending" && (
                  <button type="button" className="btn small primary" onClick={() => apply(i)}>
                    Apply
                  </button>
                )}
                {m.state === "applied" && (
                  <>
                    <span className="hint">Applied.</span>{" "}
                    <button type="button" className="btn small" onClick={() => undo(i)}>
                      Undo
                    </button>
                  </>
                )}
                {m.state === "undone" && (
                  <>
                    <span className="hint">Undone.</span>{" "}
                    <button type="button" className="btn small" onClick={() => apply(i)}>
                      Apply again
                    </button>
                  </>
                )}
              </div>
            )}
          </div>
        ))}
        {sending && (
          <div className="chat-msg assistant">
            <p className="hint">Thinking...</p>
          </div>
        )}
        <div ref={end} />
      </div>

      <form
        className="chat-input"
        onSubmit={(e) => {
          e.preventDefault();
          send(input);
        }}
      >
        <label htmlFor="chat-box" className="sr-only">
          Message to the AI
        </label>
        {pending.length > 0 && (
          <div className="chat-images pending">
            {pending.map((img, k) => (
              <span key={k} className="chat-thumb">
                {/* eslint-disable-next-line @next/next/no-img-element */}
                <img src={img.url} alt={`Image ${k + 1} to send`} />
                <button
                  type="button"
                  className="chat-thumb-remove"
                  aria-label={`Remove image ${k + 1}`}
                  onClick={() => setPending((p) => p.filter((_, j) => j !== k))}
                >
                  ×
                </button>
              </span>
            ))}
          </div>
        )}
        {imageError && <p className="hint warn">{imageError}</p>}
        <textarea
          id="chat-box"
          ref={box}
          rows={3}
          value={input}
          maxLength={MAX_CHARS}
          placeholder="e.g. Make slide 3 shorter, or: make a deck about solar energy. You can paste images here too."
          onChange={(e) => setInput(e.target.value)}
          onPaste={(e) => {
            const files = Array.from(e.clipboardData.files).filter((f) => f.type.startsWith("image/"));
            if (files.length > 0) {
              e.preventDefault();
              addImages(files);
            }
          }}
          onKeyDown={(e) => {
            if (e.key === "Enter" && !e.shiftKey) {
              e.preventDefault();
              send(input);
            }
          }}
        />
        <input
          ref={imageInput}
          type="file"
          accept="image/png,image/jpeg,image/webp,image/gif"
          multiple
          hidden
          aria-label="Attach images"
          onChange={(e) => {
            const files = Array.from(e.target.files ?? []);
            e.target.value = "";
            addImages(files);
          }}
        />
        <div className="chat-actions">
          <button
            type="button"
            className="mini"
            onClick={() => imageInput.current?.click()}
            disabled={sending || adding || pending.length >= MAX_IMAGES}
          >
            {adding ? "Adding" : "Add image"}
          </button>
          <span className="hint">
            {input.length > MAX_CHARS * 0.8
              ? `${input.length.toLocaleString()}/${MAX_CHARS.toLocaleString()}`
              : "Enter to send, Shift+Enter for a new line"}
          </span>
          {messages.length > 0 && !sending && (
            <button type="button" className="mini" onClick={() => setMessages([])}>
              Clear chat
            </button>
          )}
          <button
            type="submit"
            className="btn small primary"
            disabled={sending || adding || (!input.trim() && pending.length === 0)}
          >
            {sending ? "Sending" : "Send"}
          </button>
        </div>
      </form>
    </div>
  );
}
