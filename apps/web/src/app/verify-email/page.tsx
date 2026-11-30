import Link from "next/link";
import { VerifyEmailForm } from "./VerifyEmailForm";

export default function VerifyEmailPage() {
  return (
    <>
      <h1>Confirm your e-mail</h1>
      <noscript><p className="error">This page needs JavaScript to read the link.</p></noscript>
      <VerifyEmailForm />
      <p className="muted">Expired link? Sign in and ask for a new one on <Link href="/account">your account page</Link>.</p>
    </>
  );
}
