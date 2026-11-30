"use client";

import Link from "next/link";
import { useActionState } from "react";
import { useLinkToken } from "@/lib/useLinkToken";
import { verifyEmail, type VerifyState } from "./actions";

/** A click is required: mail scanners open links, and opening one must never use up the token. */
export function VerifyEmailForm() {
  const [state, action, pending] = useActionState<VerifyState, FormData>(verifyEmail, { error: null, verified: false });
  const linkToken = useLinkToken();
  if (state.verified) {
    return <p className="notice" role="status">Your e-mail is confirmed. <Link href="/dashboard">Continue</Link></p>;
  }
  return (
    <form action={(form) => {
      form.set("token", linkToken() ?? "");
      action(form);
    }}>
      {state.error && <p className="error" role="alert">{state.error}</p>}
      <button type="submit" disabled={pending}>{pending ? "Confirming..." : "Confirm my e-mail"}</button>
    </form>
  );
}
