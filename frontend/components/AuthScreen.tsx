"use client";

import { useState } from "react";
import { ApiError, login, signup } from "@/lib/api";
import type { User } from "@/lib/api";

interface Props {
  onDone: (user: User) => void;
  /** e.g. "Your session has expired" or "Backend not reachable" */
  notice?: string;
}

export default function AuthScreen({ onDone, notice }: Props) {
  const [mode, setMode] = useState<"login" | "signup">("login");
  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState(notice ?? "");

  const submit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (busy) return;
    setBusy(true);
    setError("");
    try {
      onDone(mode === "login" ? await login(email, password) : await signup(email, password));
    } catch (err) {
      setError(err instanceof ApiError ? err.details.join(" ") : "Something went wrong. Try again.");
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="auth">
      <form className="auth-card" onSubmit={submit}>
        <div className="brand auth-brand">
          <span className="brand-mark" aria-hidden="true">
            ST
          </span>
          <span className="brand-text">
            <span className="brand-name">DeckPilot</span>
            <span className="brand-by">by Shivesh Tripathi</span>
          </span>
        </div>
        <h1>{mode === "login" ? "Log in" : "Create your account"}</h1>
        <p className="hint">
          {mode === "login"
            ? "Your decks are saved to your account, so you can pick up where you left off."
            : "Free. Use your email and a password of at least 8 characters."}
        </p>

        <div className="field">
          <label htmlFor="auth-email">Email</label>
          <input
            id="auth-email"
            type="email"
            autoComplete="email"
            required
            maxLength={254}
            value={email}
            onChange={(e) => setEmail(e.target.value)}
          />
        </div>
        <div className="field">
          <label htmlFor="auth-password">Password</label>
          <input
            id="auth-password"
            type="password"
            autoComplete={mode === "login" ? "current-password" : "new-password"}
            required
            minLength={mode === "signup" ? 8 : undefined}
            maxLength={72}
            value={password}
            onChange={(e) => setPassword(e.target.value)}
          />
        </div>

        {error && (
          <p className="auth-error" role="alert">
            {error}
          </p>
        )}

        <button type="submit" className="btn primary auth-submit" disabled={busy}>
          {busy ? "Please wait" : mode === "login" ? "Log in" : "Sign up"}
        </button>

        <p className="hint auth-switch">
          {mode === "login" ? "New here?" : "Already have an account?"}{" "}
          <button
            type="button"
            className="link"
            onClick={() => {
              setMode(mode === "login" ? "signup" : "login");
              setError("");
            }}
          >
            {mode === "login" ? "Create an account" : "Log in"}
          </button>
        </p>
      </form>
      <p className="auth-credit">
        Crafted by <strong>Shivesh Tripathi</strong> (ST)
      </p>
    </div>
  );
}
