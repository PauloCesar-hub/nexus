"use client";

import { useEffect, useRef } from "react";
import { tokenFromHash } from "./accountToken";

/**
 * Takes the account token out of the link's fragment: kept in memory, removed from the address bar
 * and from this history entry. Returns a reader, for use when the form is submitted.
 */
export function useLinkToken(): () => string | null {
  const token = useRef<string | null>(null);
  useEffect(() => {
    function take() {
      const found = tokenFromHash(window.location.hash);
      if (!found) return;
      token.current = found;
      window.history.replaceState(null, "", window.location.pathname);
    }
    take();
    window.addEventListener("hashchange", take);   // a newer link opened in this same tab
    return () => window.removeEventListener("hashchange", take);
  }, []);
  return () => token.current;
}
