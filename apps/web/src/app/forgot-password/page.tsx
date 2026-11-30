import type { Metadata } from "next";
import Link from "next/link";
import { AuthCard } from "@/ui/parts";
import { ForgotPasswordForm } from "./ForgotPasswordForm";

export const metadata: Metadata = { title: "Forgot your password?" };

export default function ForgotPasswordPage() {
  return (
    <AuthCard title="Forgot your password?" footer={<Link href="/login">Back to sign in</Link>}>
      <ForgotPasswordForm />
    </AuthCard>
  );
}
