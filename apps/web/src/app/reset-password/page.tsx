import type { Metadata } from "next";
import Link from "next/link";
import { AuthCard } from "@/ui/parts";
import { ResetPasswordForm } from "./ResetPasswordForm";

export const metadata: Metadata = { title: "Choose a new password" };

export default function ResetPasswordPage() {
  return (
    <AuthCard title="Choose a new password" footer={<Link href="/forgot-password">Ask for a new link</Link>}>
      <noscript><p className="error">This page needs JavaScript to read the link.</p></noscript>
      <ResetPasswordForm />
    </AuthCard>
  );
}
