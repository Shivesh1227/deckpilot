"use client";

import { useCallback, useEffect, useState } from "react";
import { ApiError, adminUsers, setUserDisabled } from "@/lib/api";
import type { AdminUser } from "@/lib/api";

interface Props {
  onClose: () => void;
}

function when(iso: string | null): string {
  if (!iso) return "never";
  const d = new Date(iso);
  return Number.isNaN(d.getTime()) ? "unknown" : d.toLocaleString();
}

function activeRecently(iso: string | null): boolean {
  return !!iso && Date.now() - new Date(iso).getTime() < 24 * 60 * 60 * 1000;
}

export default function AdminPanel({ onClose }: Props) {
  const [users, setUsers] = useState<AdminUser[] | null>(null);
  const [error, setError] = useState("");
  const [filter, setFilter] = useState("");
  const [busyId, setBusyId] = useState<number | null>(null);

  const load = useCallback(async () => {
    setError("");
    try {
      setUsers(await adminUsers());
    } catch (e) {
      setError(e instanceof ApiError ? e.details.join(" ") : "Could not load users.");
    }
  }, []);

  useEffect(() => {
    load();
  }, [load]);

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => e.key === "Escape" && onClose();
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [onClose]);

  const toggle = async (u: AdminUser) => {
    if (!u.disabled && !window.confirm(`Disable ${u.email}? They are logged out and cannot log in again.`)) return;
    setBusyId(u.id);
    try {
      await setUserDisabled(u.id, !u.disabled);
      await load();
    } catch (e) {
      setError(e instanceof ApiError ? e.details.join(" ") : "Could not update the user.");
    } finally {
      setBusyId(null);
    }
  };

  const shown = (users ?? []).filter((u) => u.email.includes(filter.trim().toLowerCase()));
  const active = (users ?? []).filter((u) => activeRecently(u.lastSeenAt)).length;
  const aiTotal = (users ?? []).reduce((n, u) => n + u.aiMessages, 0);

  return (
    <div className="admin" role="dialog" aria-modal="true" aria-labelledby="admin-title">
      <div className="admin-head">
        <h1 id="admin-title">Admin</h1>
        <div className="top-actions">
          <button type="button" className="btn small" onClick={load}>
            Refresh
          </button>
          <button type="button" className="btn small primary" onClick={onClose}>
            Back to editor
          </button>
        </div>
      </div>

      {users && (
        <div className="admin-stats">
          <div>
            <strong>{users.length}</strong>
            <span>users</span>
          </div>
          <div>
            <strong>{active}</strong>
            <span>active in the last 24 h</span>
          </div>
          <div>
            <strong>{aiTotal.toLocaleString()}</strong>
            <span>AI messages in total</span>
          </div>
        </div>
      )}

      {error && <p className="auth-error">{error}</p>}

      <div className="field admin-filter">
        <label htmlFor="admin-filter">Search by email</label>
        <input id="admin-filter" type="text" value={filter} onChange={(e) => setFilter(e.target.value)} />
      </div>

      {!users && !error && <p className="hint">Loading users...</p>}
      {users && (
        <div className="admin-table-wrap">
          <table className="admin-table">
            <thead>
              <tr>
                <th scope="col">Email</th>
                <th scope="col">Signed up</th>
                <th scope="col">Last login</th>
                <th scope="col">Last active</th>
                <th scope="col">AI messages</th>
                <th scope="col">Saved work</th>
                <th scope="col">Status</th>
              </tr>
            </thead>
            <tbody>
              {shown.map((u) => (
                <tr key={u.id} data-disabled={u.disabled}>
                  <td>
                    {u.email}
                    {u.admin && <span className="tag">admin</span>}
                  </td>
                  <td>{when(u.createdAt)}</td>
                  <td>{when(u.lastLoginAt)}</td>
                  <td>{when(u.lastSeenAt)}</td>
                  <td>{u.aiMessages}</td>
                  <td>{u.hasWork ? "yes" : "no"}</td>
                  <td>
                    {u.admin ? (
                      "active"
                    ) : (
                      <button
                        type="button"
                        className={`mini${u.disabled ? "" : " danger"}`}
                        disabled={busyId === u.id}
                        onClick={() => toggle(u)}
                      >
                        {u.disabled ? "Disabled. Enable" : "Disable"}
                      </button>
                    )}
                  </td>
                </tr>
              ))}
              {shown.length === 0 && (
                <tr>
                  <td colSpan={7} className="hint">
                    No users match.
                  </td>
                </tr>
              )}
            </tbody>
          </table>
        </div>
      )}
    </div>
  );
}
