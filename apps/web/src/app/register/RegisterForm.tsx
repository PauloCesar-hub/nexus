"use client";

import { useActionState } from "react";
import { NewPasswordFields } from "@/lib/NewPasswordFields";
import { register, type RegisterState } from "./actions";

export function RegisterForm() {
  const [state, action, pending] = useActionState<RegisterState, FormData>(register, {
    error: null, email: "", displayName: "",
  });
  return (
    <form action={action}>
      <label>
        Name <input name="displayName" autoComplete="name" required maxLength={150}
          defaultValue={state.displayName} key={"name:" + state.displayName} />
      </label>
      <label>
        E-mail <input name="email" type="email" autoComplete="username" required maxLength={320}
          defaultValue={state.email} key={"email:" + state.email} />
      </label>
      <NewPasswordFields />
      {state.error && <p className="error" role="alert">{state.error}</p>}
      <button type="submit" disabled={pending}>{pending ? "Creating..." : "Create account"}</button>
    </form>
  );
}
