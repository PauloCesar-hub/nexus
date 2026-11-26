import type { NextConfig } from "next";

/**
 * ADR-057. Cache Components is OFF on purpose: every page is per-user, read with the caller's
 * session, so nothing here may be prerendered or shared between users.
 */
const nextConfig: NextConfig = {
  poweredByHeader: false,
  // The image ships only the files the server traces to (ADR-061), not the whole node_modules.
  output: "standalone",
  async headers() {
    return [
      {
        // Pages are per-user: never stored by a browser or a shared cache. Hashed static
        // assets under /_next/static keep Next's own long-lived caching.
        source: "/((?!_next/static).*)",
        headers: [
          { key: "X-Frame-Options", value: "DENY" },
          { key: "X-Content-Type-Options", value: "nosniff" },
          { key: "Referrer-Policy", value: "same-origin" },
          { key: "Cache-Control", value: "no-store" },
        ],
      },
    ];
  },
};

export default nextConfig;
