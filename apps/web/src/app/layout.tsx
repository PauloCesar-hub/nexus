import type { Metadata } from "next";
import { cookies } from "next/headers";
import Link from "next/link";
import { logout } from "./actions";
import "./globals.css";

export const metadata: Metadata = { title: "Nexus" };

export default async function RootLayout({ children }: Readonly<{ children: React.ReactNode }>) {
  const signedIn = (await cookies()).has("nx_rt");
  return (
    <html lang="en">
      <body>
        <header>
          <strong>Nexus</strong>
          <nav>{signedIn && <><Link href="/projects">Projects</Link> <Link href="/account">Account</Link></>}</nav>
          {signedIn && (
            <form action={logout}>
              <button type="submit">Log out</button>
            </form>
          )}
        </header>
        <main>{children}</main>
      </body>
    </html>
  );
}
