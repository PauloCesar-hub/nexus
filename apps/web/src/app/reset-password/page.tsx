import Link from "next/link";
import { ResetPasswordForm } from "./ResetPasswordForm";

export default function ResetPasswordPage() {
  return (
    <>
      <h1>Choose a new password</h1>
      <noscript><p className="error">This page needs JavaScript to read the link.</p></noscript>
      <ResetPasswordForm />
      <p><Link href="/forgot-password">Ask for a new link</Link></p>
    </>
  );
}
