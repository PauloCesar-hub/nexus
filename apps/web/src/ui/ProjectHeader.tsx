import Link from "next/link";
import type { components } from "@/api/schema";
import type { Api } from "@/server/api";
import { organizationName } from "@/server/people";
import { Icon, type IconName } from "./icons";
import { Breadcrumbs } from "./parts";

export type ProjectTab = "issues" | "environments" | "incidents" | "automation" | "assistant" | "labels" | "settings";

const TABS: { tab: ProjectTab; label: string; icon: IconName; path: string }[] = [
  { tab: "issues", label: "Issues", icon: "issue", path: "" },
  { tab: "environments", label: "Environments", icon: "rocket", path: "/environments" },
  { tab: "incidents", label: "Incidents", icon: "alert", path: "/incidents" },
  { tab: "automation", label: "Automation", icon: "automation", path: "/automation" },
  { tab: "assistant", label: "Assistant", icon: "chat", path: "/assistant" },
  { tab: "labels", label: "Labels", icon: "tag", path: "/labels" },
  { tab: "settings", label: "Settings", icon: "settings", path: "/settings" },
];

/** The same top on every page of a project. `page` is the current page, when it is not a tab. */
export async function ProjectHeader({ api, project, active, page, children }: {
  api: Api; project: components["schemas"]["ProjectResponse"]; active: ProjectTab; page?: string;
  children?: React.ReactNode;
}) {
  const organization = await organizationName(api, project.organizationId);
  const home = `/projects/${project.id}`;
  return (
    <>
      <Breadcrumbs items={[
        { label: organization, href: `/projects?${new URLSearchParams({ org: project.organizationId ?? "" })}` },
        { label: project.name ?? "", href: page || active !== "issues" ? home : undefined },
        ...(page ? [{ label: page }] : []),
      ]} />
      <div className="page-head">
        <h1>{project.key} - {project.name}</h1>
        <span className="badge">
          {project.visibility === "PRIVATE" ? <><Icon name="lock" />Private</> : "Organization"}
        </span>
        {project.archived && <span className="badge">Archived: read-only</span>}
        {children}
      </div>
      <nav className="project-tabs" aria-label="Project">
        {TABS.map(({ tab, label, icon, path }) => (
          <Link key={tab} href={home + path} aria-current={tab === active ? "page" : undefined}>
            <Icon name={icon} />{label}
          </Link>
        ))}
      </nav>
    </>
  );
}
