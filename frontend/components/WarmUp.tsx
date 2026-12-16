"use client";

import { useEffect } from "react";
import { API_BASE } from "@/lib/api";

/**
 * Free hosts put the backend to sleep after a while. Pinging it when the page opens
 * wakes it up while the user is still looking at the editor.
 */
export default function WarmUp() {
  useEffect(() => {
    fetch(`${API_BASE}/api/decks/sample`).catch(() => {
      /* backend asleep or offline: the real request will show a proper error */
    });
  }, []);
  return null;
}
