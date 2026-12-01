import Link from "next/link";
import type { Api } from "@/server/api";
import { organizationName } from "@/server/people";
import { Icon, type IconName } from "./icons";
import { Breadcrumbs } from "./parts";

export type OrganizationTab = "members" | "teams" | "incidents" | "audit";

const TABS: { tab: OrganizationTab; label: string; icon: IconName }[] = [
  { tab: "members", label: "Members", icon: "people" },
  { tab: "teams", label: "Teams", icon: "team" },
  { tab: "incidents", label: "Incidents", icon: "alert" },
  { tab: "audit", label: "Audit log", icon: "log" },
];

/** The same top on every page of an organization. `page` is the current page, when it is not a tab. */
export async function OrganizationHeader({ api, id, active, page }: {
  api: Api; id: string; active: OrganizationTab; page?: string;
}) {
  const name = await organizationName(api, id);
  const home = `/organizations/${id}`;
  const current = TABS.find(({ tab }) => tab === active)!;
  return (
    <>
      <Breadcrumbs items={[
        { label: name, href: `/projects?${new URLSearchParams({ org: id })}` },
        { label: current.label, href: page ? `${home}/${active}` : undefined },
        ...(page ? [{ label: page }] : []),
      ]} />
      <nav className="project-tabs" aria-label="Organization">
        {TABS.map(({ tab, label, icon }) => (
          <Link key={tab} href={`${home}/${tab}`} aria-current={tab === active ? "page" : undefined}>
            <Icon name={icon} />{label}
          </Link>
        ))}
      </nav>
    </>
  );
}
