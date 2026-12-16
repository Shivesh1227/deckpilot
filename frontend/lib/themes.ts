// Mirrors Themes.java on the backend so the preview matches the downloaded file.
export interface ThemeColors {
  id: string;
  label: string;
  background: string;
  title: string;
  text: string;
  accent: string;
  muted: string;
}

export const THEMES: ThemeColors[] = [
  {
    id: "midnight",
    label: "Midnight",
    background: "#12162B",
    title: "#FFFFFF",
    text: "#D9DEEC",
    accent: "#4FD1C5",
    muted: "#8A93B2",
  },
  {
    id: "clean",
    label: "Clean",
    background: "#FAFAF7",
    title: "#1A1F36",
    text: "#2B2F3A",
    accent: "#2F6FED",
    muted: "#7A808C",
  },
];

export function themeById(id: string): ThemeColors {
  return THEMES.find((t) => t.id === id) ?? THEMES[0];
}
