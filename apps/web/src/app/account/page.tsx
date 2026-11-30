import type { Metadata } from "next";
import Link from "next/link";
import { ChangeForm } from "@/lib/ChangeForm";
import { orPage } from "@/lib/load";
import { signedInApi } from "@/server/session";
import { Avatar } from "@/ui/parts";
import { changePassword, deactivateAccount } from "./actions";
import { ResendVerification } from "./ResendVerification";

export const metadata: Metadata = { title: "Your account" };

export default async function AccountPage() {
  const me = orPage(await (await signedInApi()).GET("/me"));
  return (
    <div className="narrow">
      <div className="page-head">
        <Avatar name={me.displayName ?? ""} seed={me.userId} size={64} />
        <div>
          <h1>{me.displayName}</h1>
          <span className="muted">{me.email}</span>
        </div>
      </div>
      <section className="card">
        <h2>E-mail</h2>
        {me.emailVerified ? <p>Your e-mail is confirmed.</p> : (
          <>
            <p>Your e-mail is not confirmed yet.</p>
            <ResendVerification />
          </>
        )}
      </section>
      <section className="card">
        <h2>Password</h2>
        <p className="muted">Changing it signs you out everywhere, including here.</p>
        <ChangeForm action={changePassword} submit="Change password"
          fields={[
            { name: "currentPassword", label: "Current password", value: "", type: "password", maxLength: 256, autoComplete: "current-password" },
            {
              name: "newPassword", label: "New password", value: "", type: "password", maxLength: 256, autoComplete: "new-password",
              hint: "At least 8 characters and at most 72 bytes. No emoji, and no space at the start or end.",
            },
            { name: "confirmation", label: "Repeat the new password", value: "", type: "password", maxLength: 256, autoComplete: "new-password" },
          ]} />
        <p className="form-foot"><Link href="/forgot-password">I do not know my current password</Link></p>
      </section>
      <section className="card danger-zone">
        <h2>Deactivate the account</h2>
        <p className="muted">
          You will not be able to sign in, and there is no way to undo this here. What you wrote stays. If you are the
          only owner of an organization, make someone else an owner first.
        </p>
        <ChangeForm action={deactivateAccount} submit="Deactivate my account" danger
          confirm="Deactivate your account? You cannot undo this here."
          fields={[{ name: "currentPassword", label: "Current password", value: "", type: "password", maxLength: 256, autoComplete: "current-password" }]} />
      </section>
    </div>
  );
}
