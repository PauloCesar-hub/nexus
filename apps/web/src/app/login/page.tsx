import Link from "next/link";
import { safeNext } from "@/server/tokens";
import { LoginForm } from "./LoginForm";

/** A closed set: the text never comes from the URL. */
const NOTICES = new Map([
  ["registered", "Account created. Sign in, and confirm your e-mail with the link we sent."],
  ["password-reset", "Your password was changed. Sign in with the new one."],
]);

type Query = Promise<{ next?: string | string[]; notice?: string | string[] }>;

export default async function LoginPage({ searchParams }: { searchParams: Query }) {
  const { next, notice } = await searchParams;
  const text = typeof notice === "string" ? NOTICES.get(notice) : undefined;
  return (
    <>
      <h1>Sign in</h1>
      {text && <p className="notice" role="status">{text}</p>}
      <LoginForm next={safeNext(next)} />
      <p><Link href="/register">Create an account</Link></p>
      <p><Link href="/forgot-password">Forgot your password?</Link></p>
    </>
  );
}
