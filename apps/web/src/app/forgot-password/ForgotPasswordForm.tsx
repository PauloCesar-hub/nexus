"use client";

import { useActionState } from "react";
import { requestReset, type ForgotState } from "./actions";

export function ForgotPasswordForm() {
  const [state, action, pending] = useActionState<ForgotState, FormData>(requestReset, { error: null, sent: false });
  if (state.sent) {
    return (
      <p className="notice" role="status">
        If an account uses that e-mail, check its inbox in a moment for a link to choose a new password. Links are
        valid for 30 minutes. If one was sent less than a minute ago, no other is sent.
      </p>
    );
  }
  return (
    <form action={action}>
      <label>
        E-mail <input name="email" type="email" autoComplete="username" required maxLength={320} />
      </label>
      {state.error && <p className="error" role="alert">{state.error}</p>}
      <button type="submit" disabled={pending}>{pending ? "Sending..." : "Send the link"}</button>
    </form>
  );
}
