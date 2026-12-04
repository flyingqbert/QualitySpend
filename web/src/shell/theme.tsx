"use client";

import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from "react";

/** Accounts › Appearance (PLAN §5): System follows the OS; Light/Dark set `data-theme` on <html>. */
export type ThemePreference = "system" | "light" | "dark";

/** Also read by public/theme.js before first paint, so a stored choice doesn't flash. Keep the two in step. */
export const THEME_KEY = "qs.theme";

export function applyTheme(pref: ThemePreference, root: HTMLElement = document.documentElement) {
  if (pref === "system") delete root.dataset.theme;
  else root.dataset.theme = pref;
}

function stored(): ThemePreference {
  try {
    const v = localStorage.getItem(THEME_KEY);
    return v === "light" || v === "dark" ? v : "system";
  } catch {
    return "system";
  }
}

const ThemeContext = createContext<{ theme: ThemePreference; setTheme: (t: ThemePreference) => void } | null>(null);

export function ThemeProvider({ children }: { children: ReactNode }) {
  const [theme, setThemeState] = useState<ThemePreference>("system");
  useEffect(() => setThemeState(stored()), []);
  const setTheme = useCallback((t: ThemePreference) => {
    try {
      if (t === "system") localStorage.removeItem(THEME_KEY);
      else localStorage.setItem(THEME_KEY, t);
    } catch {
      // Not stored (private mode): still applies to this page.
    }
    applyTheme(t);
    setThemeState(t);
  }, []);
  const value = useMemo(() => ({ theme, setTheme }), [theme, setTheme]);
  return <ThemeContext.Provider value={value}>{children}</ThemeContext.Provider>;
}

export function useTheme() {
  const value = useContext(ThemeContext);
  if (!value) throw new Error("useTheme outside ThemeProvider");
  return value;
}
