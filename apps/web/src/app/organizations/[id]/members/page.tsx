import { randomUUID } from "node:crypto";
import Link from "next/link";
import { DraftForm } from "@/lib/DraftForm";
import { orPage } from "@/lib/load";
import { signedInApi } from "@/server/session";
import { addMember } from "./actions";

/** What a role may do is decided by the API (ADR-013): a refused request shows its error. */
export default async function MembersPage({ params, searchParams }: {
  params: Promise<{ id: string }>;
  searchParams: Promise<{ cursor?: string | string[] }>;
}) {
  const { id } = await params;
  const { cursor } = await searchParams;
  const api = await signedInApi();
  const members = orPage(await api.GET("/organizations/{organizationId}/members", {
    params: {
      path: { organizationId: id },
      query: { limit: 50, cursor: typeof cursor === "string" ? cursor : undefined },
    },
  }));
  return (
    <>
      <h1>Members</h1>
      <table>
        <thead><tr><th>Name</th><th>E-mail</th><th>Role</th></tr></thead>
        <tbody>
          {(members.items ?? []).map((member) => (
            <tr key={member.userId}>
              <td>{member.displayName}</td><td>{member.email}</td><td>{member.role}</td>
            </tr>
          ))}
        </tbody>
      </table>
      {members.nextCursor && (
        <p><Link href={`?${new URLSearchParams({ cursor: members.nextCursor })}`}>Next members</Link></p>
      )}
      <h2>Add a member</h2>
      <DraftForm key={id} action={addMember} hidden={{ organizationId: id }} initialKey={randomUUID()} submit="Add member"
        fields={[
          { name: "email", label: "E-mail", type: "email", maxLength: 320, hint: "The person needs an account first." },
          {
            name: "role", label: "Role", initial: "MEMBER",
            options: [
              { value: "MEMBER", label: "Member" },
              { value: "ADMIN", label: "Admin" },
              { value: "OWNER", label: "Owner" },
            ],
          },
        ]} />
      <p><Link href={`/projects?${new URLSearchParams({ org: id })}`}>Back to projects</Link></p>
    </>
  );
}
