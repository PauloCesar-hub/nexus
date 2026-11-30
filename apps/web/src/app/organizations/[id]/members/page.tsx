import type { Metadata } from "next";
import { randomUUID } from "node:crypto";
import Link from "next/link";
import { ActionButton } from "@/lib/ActionButton";
import { ChangeForm } from "@/lib/ChangeForm";
import { DraftForm } from "@/lib/DraftForm";
import { orPage } from "@/lib/load";
import { organizationName } from "@/server/people";
import { signedInApi } from "@/server/session";
import { Avatar, Breadcrumbs } from "@/ui/parts";
import { addMember, changeRole, removeMember } from "./actions";

const ROLES = [
  { value: "MEMBER", label: "Member" },
  { value: "ADMIN", label: "Admin" },
  { value: "OWNER", label: "Owner" },
];

export const metadata: Metadata = { title: "Members" };

/** What a role may do is decided by the API (ADR-013): a refused request shows its error. */
export default async function MembersPage({ params, searchParams }: {
  params: Promise<{ id: string }>;
  searchParams: Promise<{ cursor?: string | string[] }>;
}) {
  const { id } = await params;
  const { cursor } = await searchParams;
  const api = await signedInApi();
  const [page, organization, mePage] = await Promise.all([
    api.GET("/organizations/{organizationId}/members", {
      params: {
        path: { organizationId: id },
        query: { limit: 50, cursor: typeof cursor === "string" ? cursor : undefined },
      },
    }),
    organizationName(api, id),
    api.GET("/me"),
  ]);
  const me = orPage(mePage);
  const members = orPage(page);
  return (
    <>
      <Breadcrumbs items={[
        { label: organization, href: `/projects?${new URLSearchParams({ org: id })}` },
        { label: "Members" },
      ]} />
      <div className="page-head"><h1>Members</h1></div>
      <div className="box table-scroll">
        <table className="stack-table">
          <thead><tr><th>Name</th><th>E-mail</th><th>Role</th><th><span className="sr-only">Actions</span></th></tr></thead>
          <tbody>
            {(members.items ?? []).map((member) => (
              <tr key={member.userId}>
                <td><Avatar name={member.displayName ?? ""} seed={member.userId} size={28} />{member.displayName}</td>
                <td>{member.email}</td>
                <td>
                  <ChangeForm key={member.role} inline submit="Change" action={changeRole.bind(null, id, member.userId ?? "")}
                    confirm={`Change the role of ${member.displayName}?`}
                    fields={[{ name: "role", label: `Role of ${member.displayName}`, value: member.role ?? "MEMBER", options: ROLES }]} />
                </td>
                <td className="cell-end">
                  <ActionButton danger
                    confirm={member.userId === me.userId
                      ? "Leave? You lose access, and someone has to add you again."
                      : `Remove ${member.displayName}? They lose access to all its projects.`}
                    action={removeMember.bind(null, id, member.userId ?? "", member.userId === me.userId)}>
                    {member.userId === me.userId ? "Leave" : "Remove"}
                  </ActionButton>
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      {members.nextCursor && (
        <div className="pager">
          <Link href={`?${new URLSearchParams({ cursor: members.nextCursor })}`}>Next members</Link>
        </div>
      )}
      <section className="card aside-form">
        <h2>Add a member</h2>
        <DraftForm key={id} action={addMember} hidden={{ organizationId: id }} initialKey={randomUUID()} submit="Add member"
          fields={[
            { name: "email", label: "E-mail", type: "email", maxLength: 320, hint: "The person needs an account first." },
            {
              name: "role", label: "Role", initial: "MEMBER",
              options: ROLES,
            },
          ]} />
      </section>
    </>
  );
}
