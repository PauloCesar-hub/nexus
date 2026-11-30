import Link from "next/link";
import { ForgotPasswordForm } from "./ForgotPasswordForm";

export default function ForgotPasswordPage() {
  return (
    <>
      <h1>Forgot your password?</h1>
      <ForgotPasswordForm />
      <p><Link href="/login">Back to sign in</Link></p>
    </>
  );
}
