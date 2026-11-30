import type { Metadata } from "next";
import Link from "next/link";
import { AuthCard } from "@/ui/parts";
import { RegisterForm } from "./RegisterForm";

export const metadata: Metadata = { title: "Create your account" };

export default function RegisterPage() {
  return (
    <AuthCard title="Create your account" footer={<Link href="/login">I already have an account</Link>}>
      <RegisterForm />
    </AuthCard>
  );
}
