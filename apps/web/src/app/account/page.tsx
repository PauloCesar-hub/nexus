import Link from "next/link";
import { orPage } from "@/lib/load";
import { signedInApi } from "@/server/session";
import { ResendVerification } from "./ResendVerification";

export default async function AccountPage() {
  const me = orPage(await (await signedInApi()).GET("/me"));
  return (
    <>
      <h1>Your account</h1>
      <p>{me.displayName} - {me.email}</p>
      {me.emailVerified ? <p>Your e-mail is confirmed.</p> : (
        <>
          <p>Your e-mail is not confirmed yet.</p>
          <ResendVerification />
        </>
      )}
      <p><Link href="/forgot-password">Change the password by e-mail</Link></p>
    </>
  );
}
