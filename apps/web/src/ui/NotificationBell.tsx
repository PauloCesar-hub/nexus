"use client";

import Link from "next/link";
import { usePathname } from "next/navigation";
import { useEffect, useState } from "react";
import { badgeText, NOTIFICATIONS_CHANGED, parseUnread } from "@/lib/notifications";
import { Icon } from "./icons";

const INTERVAL_MS = 60_000;

/**
 * The unread count: on every page change, when the tab becomes visible, after something is marked
 * as read, and once a minute while the tab is visible. If it cannot be read, the last number stays.
 */
export function NotificationBell() {
  const pathname = usePathname();
  const [unread, setUnread] = useState(0);

  useEffect(() => {
    let current: AbortController | null = null;
    async function count() {
      if (document.visibilityState !== "visible") return;
      current?.abort();   // only the newest answer counts
      const mine = current = new AbortController();
      try {
        const response = await fetch("/notifications/count", { signal: mine.signal, cache: "no-store" });
        const value = response.ok ? parseUnread(await response.json()) : null;
        if (value !== null && !mine.signal.aborted) setUnread(value);
      } catch {
        // offline, aborted, or not JSON
      }
    }
    void count();
    const timer = setInterval(count, INTERVAL_MS);
    document.addEventListener("visibilitychange", count);
    window.addEventListener(NOTIFICATIONS_CHANGED, count);
    return () => {
      current?.abort();
      clearInterval(timer);
      document.removeEventListener("visibilitychange", count);
      window.removeEventListener(NOTIFICATIONS_CHANGED, count);
    };
  }, [pathname]);

  const label = unread === 0 ? "Notifications" : `Notifications, ${unread} unread`;
  return (
    <Link href="/notifications" className="icon-button bell" aria-label={label} title={label} prefetch={false}>
      <Icon name="bell" />
      {/* key: a new number plays its small animation */}
      {unread > 0 && <span key={unread} className="bell-count" aria-hidden="true">{badgeText(unread)}</span>}
    </Link>
  );
}
