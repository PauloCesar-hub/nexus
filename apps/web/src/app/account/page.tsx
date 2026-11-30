import type { Metadata } from "next";
import Link from "next/link";
import { orPage } from "@/lib/load";
import { signedInApi } from "@/server/session";
import { Avatar } from "@/ui/parts";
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
        <p className="muted">We send a link to your e-mail. Changing the password signs out your other sessions.</p>
        <p><Link className="button secondary" href="/forgot-password">Change the password by e-mail</Link></p>
      </section>
    </div>
  );
}
