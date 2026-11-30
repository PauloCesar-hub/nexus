"use client";

import { Icon } from "./icons";

/**
 * Switches light/dark in the browser only. Deliberately not a Server Action: setting a cookie in
 * one re-renders the page, which could reset an open editor (ADR-058). The layout reads the
 * cookie on the next load, so that load does not flash the wrong theme.
 */
export function ThemeToggle() {
  return (
    <button type="button" className="icon-button" aria-label="Switch between light and dark" title="Light or dark"
      onClick={() => {
        const root = document.documentElement;
        const dark = root.dataset.theme
          ? root.dataset.theme === "dark"
          : window.matchMedia("(prefers-color-scheme: dark)").matches;
        const next = dark ? "light" : "dark";
        root.dataset.theme = next;
        document.cookie = `nx_theme=${next}; path=/; max-age=31536000; SameSite=Lax`;
      }}>
      <Icon name="theme" />
    </button>
  );
}
