/** Nexus's own icons (16x16, current colour). Decorative: the text next to them carries the meaning. */
const PATHS = {
  project: <><rect x="2" y="2.5" width="12" height="11" rx="2" /><path d="M2 6h12M5.5 6v7.5" /></>,
  issue: <><circle cx="8" cy="8" r="6" /><circle cx="8" cy="8" r="1.4" fill="currentColor" stroke="none" /></>,
  people: <><circle cx="6" cy="5.5" r="2.5" /><path d="M1.5 13.5c.3-2.8 2-4.3 4.5-4.3s4.2 1.5 4.5 4.3M10.7 3.2a2.4 2.4 0 0 1 0 4.6M12 9.6c1.5.6 2.3 1.9 2.5 3.9" /></>,
  plus: <path d="M8 3v10M3 8h10" />,
  search: <><circle cx="7" cy="7" r="4.5" /><path d="m10.5 10.5 3.5 3.5" /></>,
  lock: <><rect x="3" y="7" width="10" height="7" rx="1.5" /><path d="M5 7V5a3 3 0 0 1 6 0v2" /></>,
  comment: <path d="M2.5 3.5h11v7.5h-6l-3 2.5V11h-2z" />,
  pencil: <path d="m3 13 .7-3L11 2.7 13.3 5 6 12.3z" />,
  theme: <><circle cx="8" cy="8" r="5.5" /><path d="M8 2.5a5.5 5.5 0 0 1 0 11z" fill="currentColor" /></>,
  tag: <><path d="M2.5 2.5h5.5l5.5 5.5-5.5 5.5-5.5-5.5z" /><circle cx="5.5" cy="5.5" r=".8" fill="currentColor" stroke="none" /></>,
  alert: <><path d="M8 2.2 14.5 13.5h-13z" /><path d="M8 6.5v3M8 11.5v.1" /></>,
  rocket: <><path d="M8 1.5c2.5 1.5 3.5 4 3 7.5H5c-.5-3.5.5-6 3-7.5z" /><path d="M5 7.5 3 10v2.5l2.5-1.5M11 7.5l2 2.5v2.5l-2.5-1.5M8 11v3" /></>,
  bell: <path d="M8 2a4 4 0 0 0-4 4v3l-1.5 2.5h11L12 9V6a4 4 0 0 0-4-4zM6.5 13.5a1.6 1.6 0 0 0 3 0" />,
  settings: <><circle cx="8" cy="8" r="2" /><path d="M8 1.5v2M8 12.5v2M1.5 8h2M12.5 8h2M3.4 3.4l1.4 1.4M11.2 11.2l1.4 1.4M12.6 3.4l-1.4 1.4M4.8 11.2l-1.4 1.4" /></>,
  trash: <path d="M2.5 4.5h11M6 4.5v-2h4v2M4 4.5l.6 9h6.8l.6-9M6.8 7v4M9.2 7v4" />,
  automation: <path d="M9 1.5 3.5 9H8l-1 5.5L12.5 7H8z" />,
  team: <><circle cx="8" cy="4.5" r="2.3" /><circle cx="3.5" cy="10.5" r="1.8" /><circle cx="12.5" cy="10.5" r="1.8" /><path d="M8 7v3M6.5 12.5h3" /></>,
  log: <path d="M3.5 2h9v12h-9zM6 5.5h4M6 8h4M6 10.5h2.5" />,
  code: <path d="m5.5 4.5-4 3.5 4 3.5M10.5 4.5l4 3.5-4 3.5" />,
  chat: <path d="M2.5 3h11v8h-5.5l-3 2.5V11H2.5zM5.5 7h.1M8 7h.1M10.5 7h.1" />,
  building: <><rect x="3" y="2" width="10" height="12" rx="1" /><path d="M6 5h1M9 5h1M6 8h1M9 8h1M7 14v-3h2v3" /></>,
  BACKLOG: <circle cx="8" cy="8" r="6" strokeDasharray="2.4 2.3" />,
  TODO: <circle cx="8" cy="8" r="6" />,
  IN_PROGRESS: <><circle cx="8" cy="8" r="6" /><path d="M8 4.5a3.5 3.5 0 0 1 0 7z" fill="currentColor" stroke="none" /></>,
  IN_REVIEW: <><circle cx="8" cy="8" r="6" /><circle cx="8" cy="8" r="3" fill="currentColor" stroke="none" /></>,
  DONE: <><circle cx="8" cy="8" r="6" /><path d="m5.3 8.2 1.9 1.9 3.6-4" /></>,
  CANCELLED: <><circle cx="8" cy="8" r="6" /><path d="m5.8 5.8 4.4 4.4M10.2 5.8l-4.4 4.4" /></>,
} as const;

export type IconName = keyof typeof PATHS;

export function Icon({ name }: { name: IconName }) {
  return (
    <svg className="icon" viewBox="0 0 16 16" width="16" height="16" fill="none" stroke="currentColor"
      strokeWidth="1.5" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true" focusable="false">
      {PATHS[name]}
    </svg>
  );
}

/** The Nexus mark: connected nodes forming an N. */
export function Logo({ size = 28 }: { size?: number }) {
  return (
    <svg className="logo" viewBox="0 0 32 32" width={size} height={size} aria-hidden="true" focusable="false">
      <rect width="32" height="32" rx="9" fill="var(--brand)" />
      <path d="M10 23V9l12 14V9" fill="none" stroke="#fff" strokeWidth="2.6" strokeLinecap="round" strokeLinejoin="round" />
      <g fill="#fff">
        <circle cx="10" cy="9" r="2.6" /><circle cx="10" cy="23" r="2.6" />
        <circle cx="22" cy="9" r="2.6" /><circle cx="22" cy="23" r="2.6" />
      </g>
    </svg>
  );
}
