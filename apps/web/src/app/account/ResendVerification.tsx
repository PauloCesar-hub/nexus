"use client";

import { useActionState } from "react";
import { resendVerification, type ResendState } from "./actions";

export function ResendVerification() {
  const [state, action, pending] = useActionState<ResendState>(resendVerification, { error: null, sent: false });
  return (
    <form action={action}>
      {state.sent && (
        // The API answers the same whether it sent one or not: at most one mail a minute (ADR-023).
        <p className="notice" role="status">
          Check your inbox: only the newest link works. If one was sent less than a minute ago, no other is sent.
        </p>
      )}
      {state.error && <p className="error" role="alert">{state.error}</p>}
      <button type="submit" disabled={pending}>{pending ? "Sending..." : "Send a new confirmation link"}</button>
    </form>
  );
}
