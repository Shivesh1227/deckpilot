import { Deck, SourceInfo, TemplateInfo } from "./types";

export const API_BASE = process.env.NEXT_PUBLIC_API_URL ?? "http://localhost:8080";

export class ApiError extends Error {
  constructor(
    public code: string,
    public details: string[],
    public status = 0,
  ) {
    super(code);
  }
}

// ---------------------------------------------------------------- session token

const TOKEN_KEY = "deckpilot.token";
let unauthorizedHandler: (() => void) | null = null;

export function getToken(): string | null {
  try {
    return window.localStorage.getItem(TOKEN_KEY);
  } catch {
    return null;
  }
}

export function setToken(token: string | null) {
  try {
    if (token) window.localStorage.setItem(TOKEN_KEY, token);
    else window.localStorage.removeItem(TOKEN_KEY);
  } catch {
    /* storage blocked: the session only lasts for this page */
  }
}

/** Called when the server says the session is missing or expired. */
export function onUnauthorized(handler: (() => void) | null) {
  unauthorizedHandler = handler;
}

async function send(path: string, init?: RequestInit): Promise<Response> {
  let res: Response;
  const headers = new Headers(init?.headers);
  const token = getToken();
  if (token) headers.set("Authorization", `Bearer ${token}`);
  try {
    res = await fetch(`${API_BASE}${path}`, { ...init, headers });
  } catch (e) {
    if (e instanceof DOMException && e.name === "AbortError") throw e;
    throw new ApiError("network", [
      `Cannot reach the backend at ${API_BASE}. Start it with "mvn spring-boot:run" in the backend folder.`,
    ]);
  }
  if (!res.ok) {
    let code = "request_failed";
    let details = [`The server answered with HTTP ${res.status}.`];
    try {
      const body = await res.json();
      if (body?.error) code = String(body.error);
      if (Array.isArray(body?.details)) details = body.details.map(String);
    } catch {
      /* body was not JSON, keep the defaults */
    }
    if (res.status === 401 && !path.startsWith("/api/auth/login") && !path.startsWith("/api/auth/signup")) {
      unauthorizedHandler?.();
    }
    throw new ApiError(code, details, res.status);
  }
  return res;
}

// ---------------------------------------------------------------- accounts

export interface User {
  id: number;
  email: string;
  admin: boolean;
}

async function postJson(path: string, body: unknown): Promise<Response> {
  return send(path, { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body) });
}

export async function signup(email: string, password: string): Promise<User> {
  const r = (await (await postJson("/api/auth/signup", { email, password })).json()) as { token: string; user: User };
  setToken(r.token);
  return r.user;
}

export async function login(email: string, password: string): Promise<User> {
  const r = (await (await postJson("/api/auth/login", { email, password })).json()) as { token: string; user: User };
  setToken(r.token);
  return r.user;
}

export async function logout(): Promise<void> {
  try {
    await send("/api/auth/logout", { method: "POST" });
  } finally {
    setToken(null);
  }
}

export async function me(): Promise<User> {
  return ((await (await send("/api/auth/me")).json()) as { user: User }).user;
}

// ---------------------------------------------------------------- saved work

export interface Workspace {
  deck: Deck | null;
  mode: "template" | "edit" | null;
  templateName: string | null;
  hasTemplate: boolean;
}

/** null when nothing has been saved yet. */
export async function getWorkspace(): Promise<Workspace | null> {
  const res = await send("/api/me/workspace");
  return res.status === 204 ? null : ((await res.json()) as Workspace);
}

export async function saveWorkspace(deck: Deck, mode: "template" | "edit" | null): Promise<void> {
  await send("/api/me/workspace", {
    method: "PUT",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ deck, mode }),
  });
}

export async function saveWorkspaceTemplate(file: File): Promise<void> {
  const form = new FormData();
  form.append("template", file);
  await send("/api/me/workspace/template", { method: "PUT", body: form });
}

export async function loadWorkspaceTemplate(name: string): Promise<File> {
  const blob = await (await send("/api/me/workspace/template")).blob();
  return new File([blob], name, {
    type: "application/vnd.openxmlformats-officedocument.presentationml.presentation",
  });
}

export async function deleteWorkspaceTemplate(): Promise<void> {
  await send("/api/me/workspace/template", { method: "DELETE" });
}

// ---------------------------------------------------------------- admin

export interface AdminUser {
  id: number;
  email: string;
  createdAt: string;
  lastLoginAt: string | null;
  lastSeenAt: string | null;
  disabled: boolean;
  aiMessages: number;
  hasWork: boolean;
  admin: boolean;
}

export async function adminUsers(): Promise<AdminUser[]> {
  return ((await (await send("/api/admin/users")).json()) as { users: AdminUser[] }).users;
}

export async function setUserDisabled(id: number, disabled: boolean): Promise<void> {
  await postJson(`/api/admin/users/${id}/disabled`, { disabled });
}

export async function fetchSample(): Promise<Deck> {
  const res = await send("/api/decks/sample");
  return (await res.json()) as Deck;
}

export async function inspectTemplate(template: File): Promise<TemplateInfo> {
  const form = new FormData();
  form.append("template", template);
  const res = await send("/api/templates/inspect", { method: "POST", body: form });
  return (await res.json()) as TemplateInfo;
}

/** Renders the deck into the template on the server and returns one PNG data URL per slide. */
export async function previewWithTemplate(
  deck: Deck,
  template: File,
  edit: boolean,
  signal?: AbortSignal,
): Promise<string[]> {
  const form = new FormData();
  form.append("deck", JSON.stringify(deck));
  form.append("template", template);
  form.append("edit", String(edit));
  const res = await send("/api/decks/preview-with-template", { method: "POST", body: form, signal });
  return ((await res.json()) as { slides: string[] }).slides;
}

/** Reads the text of an existing .pptx into an editable deck. Warnings list what could not be imported. */
export async function importDeck(file: File): Promise<{ deck: Deck; warnings: string[] }> {
  const form = new FormData();
  form.append("template", file);
  const res = await send("/api/templates/import", { method: "POST", body: form });
  return (await res.json()) as { deck: Deck; warnings: string[] };
}

function filenameFrom(res: Response, fallback: string): string {
  const header = res.headers.get("Content-Disposition") ?? "";
  const encoded = /filename\*=UTF-8''([^;]+)/i.exec(header);
  if (encoded) {
    try {
      return decodeURIComponent(encoded[1]);
    } catch {
      /* fall through */
    }
  }
  const plain = /filename="?([^";]+)"?/i.exec(header);
  return plain ? plain[1] : fallback;
}

/** Renders with the built-in theme, or into the uploaded template when one is given. */
export async function renderDeck(
  deck: Deck,
  template?: File | null,
  edit = false,
): Promise<{ blob: Blob; filename: string }> {
  const fallback = `${deck.meta.title || "deck"}.pptx`;
  let res: Response;
  if (template) {
    const form = new FormData();
    form.append("deck", JSON.stringify(deck));
    form.append("template", template);
    form.append("edit", String(edit));
    res = await send("/api/decks/render-with-template", { method: "POST", body: form });
  } else {
    res = await send("/api/decks/render", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(deck),
    });
  }
  return { blob: await res.blob(), filename: filenameFrom(res, fallback) };
}

export interface ChatImage {
  mimeType: string;
  /** base64 without the "data:" prefix */
  data: string;
}

export interface ChatTurn {
  role: "user" | "assistant";
  content: string;
  images?: ChatImage[];
}

export async function aiStatus(): Promise<{ enabled: boolean; providers: string[] }> {
  const res = await send("/api/ai/status");
  return (await res.json()) as { enabled: boolean; providers: string[] };
}

/** Sends the conversation and current deck. deck in the answer is a proposed full deck, or null for plain replies. */
export interface ChatAnswer {
  reply: string;
  deck: Deck | null;
  provider: string;
  /** The document was long; only the most relevant parts were used. */
  partialSource: boolean;
}

export async function aiChat(
  deck: Deck,
  messages: ChatTurn[],
  editingUpload: boolean,
  sourceId: string | null,
  signal?: AbortSignal,
): Promise<ChatAnswer> {
  const res = await send("/api/ai/chat", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ deck, messages, editingUpload, ...(sourceId ? { sourceId } : {}) }),
    signal,
  });
  return (await res.json()) as ChatAnswer;
}

export interface AiUsage {
  you: {
    unlimited: boolean;
    dayLimit?: number;
    dayUsed?: number;
    dayLeft?: number;
    minuteLeft?: number;
    resetsAt?: string;
  };
  /** Shared free-tier quota of each AI service (admins only; an estimate). */
  providers?: { name: string; used: number; limit: number; left: number; resetsAt: string }[];
}

export async function aiUsage(): Promise<AiUsage> {
  return (await (await send("/api/ai/usage")).json()) as AiUsage;
}

/** Attach a document (file) or pasted text as the source for the AI. */
export async function uploadSource(input: { file: File } | { text: string; name?: string }): Promise<SourceInfo> {
  const form = new FormData();
  if ("file" in input) {
    form.append("file", input.file);
  } else {
    form.append("text", input.text);
    if (input.name) form.append("name", input.name);
  }
  const res = await send("/api/ai/sources", { method: "POST", body: form });
  return (await res.json()) as SourceInfo;
}

export async function sourceChunks(sourceId: string, ids: string[]): Promise<{ id: string; text: string }[]> {
  const res = await send(`/api/ai/sources/${encodeURIComponent(sourceId)}/chunks?ids=${encodeURIComponent(ids.join(","))}`);
  return ((await res.json()) as { chunks: { id: string; text: string }[] }).chunks;
}
