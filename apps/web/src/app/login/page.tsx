import type { Metadata } from "next";
import Link from "next/link";
import { safeNext } from "@/server/tokens";
import { AuthCard } from "@/ui/parts";
import { LoginForm } from "./LoginForm";

export const metadata: Metadata = { title: "Sign in" };

/** A closed set: the text never comes from the URL. */
const NOTICES = new Map([
  ["registered", "Account created. Sign in, and confirm your e-mail with the link we sent."],
  ["deactivated", "Your account was deactivated."],
  ["password-reset", "Your password was changed. Sign in with the new one."],
]);

type Query = Promise<{ next?: string | string[]; notice?: string | string[] }>;

export default async function LoginPage({ searchParams }: { searchParams: Query }) {
  const { next, notice } = await searchParams;
  const text = typeof notice === "string" ? NOTICES.get(notice) : undefined;
  return (
    <AuthCard title="Sign in to Nexus" footer={(
      <>
        <Link href="/register">Create an account</Link>
        <Link href="/forgot-password">Forgot your password?</Link>
      </>
    )}>
      {text && <p className="notice" role="status">{text}</p>}
      <LoginForm next={safeNext(next)} />
    </AuthCard>
  );
}
