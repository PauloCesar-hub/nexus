import Link from "next/link";
import type { ReactNode } from "react";
import { hueOf, initials, relativeTime, safeColor } from "@/lib/format";
import { labelOf, STATUSES } from "@/lib/issues";
import { Icon, Logo, type IconName } from "./icons";

export function Avatar({ name, seed, size = 20 }: { name: string; seed?: string; size?: number }) {
  return (
    <span className="avatar" aria-hidden="true" title={name}
      style={{ width: size, height: size, fontSize: size * 0.42, background: `hsl(${hueOf(seed ?? name)} 45% 34%)` }}>
      {initials(name)}
    </span>
  );
}

/** The server and the browser can be a minute apart: that difference is expected. */
export function TimeAgo({ iso }: { iso?: string }) {
  return <time dateTime={iso} title={iso} suppressHydrationWarning>{relativeTime(iso)}</time>;
}

function statusIcon(status?: string): IconName {
  return (STATUSES as readonly string[]).includes(status ?? "") ? (status as IconName) : "issue";
}

export function StatusIcon({ status }: { status?: string }) {
  return (
    <span className="status-icon" data-status={status}>
      <Icon name={statusIcon(status)} />
      <span className="sr-only">{labelOf(status)}</span>
    </span>
  );
}

export function StatusPill({ status }: { status?: string }) {
  return <span className="status-pill" data-status={status}><Icon name={statusIcon(status)} />{labelOf(status)}</span>;
}

export function Priority({ value }: { value?: string }) {
  return <span className="priority" data-priority={value}>{labelOf(value)}</span>;
}

export function LabelChip({ name, color }: { name?: string; color?: string }) {
  return (
    <span className="label-chip">
      <span className="label-dot" style={{ background: safeColor(color) ?? "var(--muted)" }} />
      {name}
    </span>
  );
}

export type Crumb = { label: string; href?: string };

export function Breadcrumbs({ items }: { items: Crumb[] }) {
  return (
    <nav className="crumbs" aria-label="Breadcrumb">
      <ol>
        {items.map((item, index) => (
          <li key={index} aria-current={item.href ? undefined : "page"}>
            {item.href ? <Link href={item.href}>{item.label}</Link> : item.label}
          </li>
        ))}
      </ol>
    </nav>
  );
}

export function EmptyState({ icon, title, children }: { icon: IconName; title: string; children?: ReactNode }) {
  return <div className="empty"><Icon name={icon} /><h2>{title}</h2>{children}</div>;
}

/** A centred card, for the pages that need no session. */
export function AuthCard({ title, children, footer }: { title: string; children: ReactNode; footer?: ReactNode }) {
  return (
    <div className="auth">
      <Logo size={48} />
      <h1>{title}</h1>
      <div className="card">{children}</div>
      {footer && <div className="card auth-footer">{footer}</div>}
    </div>
  );
}
