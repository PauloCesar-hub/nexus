"use client";

import { useActionState } from "react";
import { NewPasswordFields } from "@/lib/NewPasswordFields";
import { useLinkToken } from "@/lib/useLinkToken";
import { resetPassword, type ResetState } from "./actions";

export function ResetPasswordForm() {
  const [state, action, pending] = useActionState<ResetState, FormData>(resetPassword, { error: null });
  const linkToken = useLinkToken();
  return (
    <form action={(form) => {
      form.set("token", linkToken() ?? "");
      action(form);
    }}>
      <NewPasswordFields />
      {state.error && <p className="error" role="alert">{state.error}</p>}
      <button type="submit" disabled={pending}>{pending ? "Saving..." : "Save the new password"}</button>
    </form>
  );
}
