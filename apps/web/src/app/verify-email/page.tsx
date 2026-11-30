import type { Metadata } from "next";
import Link from "next/link";
import { AuthCard } from "@/ui/parts";
import { VerifyEmailForm } from "./VerifyEmailForm";

export const metadata: Metadata = { title: "Confirm your e-mail" };

export default function VerifyEmailPage() {
  return (
    <AuthCard title="Confirm your e-mail" footer={(
      <span className="muted">
        Expired link? Sign in and ask for a new one on <Link href="/account">your account page</Link>.
      </span>
    )}>
      <noscript><p className="error">This page needs JavaScript to read the link.</p></noscript>
      <VerifyEmailForm />
    </AuthCard>
  );
}
