import type { Metadata, Viewport } from "next";
import { cookies } from "next/headers";
import Link from "next/link";
import { Logo } from "@/ui/icons";
import { NotificationBell } from "@/ui/NotificationBell";
import { ThemeToggle } from "@/ui/ThemeToggle";
import { logout } from "./actions";
import "./globals.css";
import "./glass.css";

export const metadata: Metadata = { title: { default: "Nexus", template: "%s - Nexus" } };
export const viewport: Viewport = { colorScheme: "light dark" };

export default async function RootLayout({ children }: Readonly<{ children: React.ReactNode }>) {
  const jar = await cookies();
  const signedIn = jar.has("nx_rt");
  const chosen = jar.get("nx_theme")?.value;
  const theme = chosen === "light" || chosen === "dark" ? chosen : undefined;   // none = follow the system
  return (
    <html lang="en" data-theme={theme} suppressHydrationWarning>
      <body>
        <a className="skip" href="#content">Skip to the content</a>
        <header className="app-header">
          <Link href={signedIn ? "/dashboard" : "/login"} className="brand" aria-label="Nexus home">
            <Logo /> <span>Nexus</span>
          </Link>
          <nav aria-label="Main">
            {signedIn && <><Link href="/dashboard" className="nav-home">Dashboard</Link> <Link href="/projects">Projects</Link> <Link href="/account">Account</Link></>}
          </nav>
          {signedIn && <NotificationBell />}
          <ThemeToggle />
          {signedIn && (
            <form action={logout}>
              <button type="submit" className="header-button">Log out</button>
            </form>
          )}
        </header>
        <main id="content">{children}</main>
      </body>
    </html>
  );
}
