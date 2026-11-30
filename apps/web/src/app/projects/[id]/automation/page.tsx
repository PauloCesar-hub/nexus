import type { Metadata } from "next";
import { randomUUID } from "node:crypto";
import Link from "next/link";
import type { components } from "@/api/schema";
import { ActionButton } from "@/lib/ActionButton";
import { DraftForm } from "@/lib/DraftForm";
import { orPage } from "@/lib/load";
import { COMPARATORS, comparatorSymbol, DEPLOYMENT_RESULTS, SEVERITIES } from "@/lib/operations";
import { sentence } from "@/lib/overview";
import { signedInApi } from "@/server/session";
import { ProjectHeader } from "@/ui/ProjectHeader";
import { createAlertRule, createAutomation, disableAlertRule, setAutomationEnabled } from "./actions";

export const metadata: Metadata = { title: "Automation" };

/** The rule in one sentence. */
function explain(automation: components["schemas"]["AutomationResponse"], environments: Map<string, string>): string {
  if (automation.trigger === "DEPLOYMENT_FINISHED") {
    const results = (automation.statuses ?? []).map((status) => sentence(status).toLowerCase()).sort().join(", ");
    const where = automation.environmentId ? ` to ${environments.get(automation.environmentId) ?? "an environment"}` : "";
    return `When a deployment${where} ends${results ? ` as ${results}` : ""}, open a ${automation.severity} incident.`;
  }
  const severity = automation.minSeverity ? ` of ${automation.minSeverity} or more severe` : "";
  return `When an incident${severity} opens, add a note: "${automation.note ?? ""}"`;
}

export default async function AutomationPage({ params }: { params: Promise<{ id: string }> }) {
  const { id } = await params;
  const api = await signedInApi();
  const path = { projectId: id };
  const [projectPage, rulePage, automationPage, environmentPage] = await Promise.all([
    api.GET("/projects/{id}", { params: { path: { id } } }),
    api.GET("/projects/{projectId}/alert-rules", { params: { path } }),
    api.GET("/projects/{projectId}/automations", { params: { path } }),
    api.GET("/projects/{projectId}/environments", { params: { path, query: { includeArchived: true } } }),
  ]);
  const project = orPage(projectPage);
  const rules = orPage(rulePage);
  const automations = orPage(automationPage);
  const environments = orPage(environmentPage);
  const names = new Map(environments.map((environment) => [environment.id ?? "", environment.name ?? ""]));
  const inAny = [
    { value: "", label: "Any environment" },
    ...environments.filter((environment) => !environment.archived)
      .map((environment) => ({ value: environment.id ?? "", label: environment.name ?? "" })),
  ];
  const editable = !project.archived;

  return (
    <>
      <ProjectHeader api={api} project={project} active="automation" />
      <p className="muted">Only people who manage the project can change these rules. To change one, disable it and create another.</p>

      <section className="spaced">
        <div className="box">
          <div className="box-head"><h2>Alert rules</h2></div>
          {rules.length === 0 && <p className="panel-text muted">No alert rules. They open an incident when a metric crosses a limit.</p>}
          <ul>
            {rules.map((rule) => (
              <li key={rule.id} className="row">
                <div className="row-main">
                  <strong>{rule.metric} {comparatorSymbol(rule.comparator)} {rule.threshold}</strong>
                  <div className="row-meta">
                    Opens a {rule.severity} incident - {rule.environmentId ? names.get(rule.environmentId) ?? "an environment" : "any environment"}
                  </div>
                </div>
                {rule.enabled ? editable && (
                  <ActionButton danger confirm="Disable it? It cannot be enabled again."
                    action={disableAlertRule.bind(null, id, rule.id ?? "")}>Disable</ActionButton>
                ) : <span className="badge">Disabled</span>}
              </li>
            ))}
          </ul>
        </div>
        {editable && (
          <details className="card creator">
            <summary>New alert rule</summary>
            <DraftForm key={id} action={createAlertRule} hidden={{ projectId: id }} initialKey={randomUUID()}
              submit="Create alert rule"
              fields={[
                {
                  name: "metric", label: "Metric", maxLength: 64, pattern: "[a-z][a-z0-9_.]*",
                  hint: "For example error_rate. Values are sent through the API.",
                },
                { name: "comparator", label: "Open an incident when it is", initial: "GT", options: COMPARATORS },
                { name: "threshold", label: "Threshold", type: "number" },
                { name: "severity", label: "Incident severity", initial: "SEV2", options: SEVERITIES },
                { name: "environmentId", label: "Environment", optional: true, options: inAny },
              ]} />
          </details>
        )}
      </section>

      <section className="spaced">
        <div className="box">
          <div className="box-head"><h2>Automations</h2></div>
          {automations.length === 0 && <p className="panel-text muted">No automations.</p>}
          <ul>
            {automations.map((automation) => (
              <li key={automation.id} className="row">
                <div className="row-main">
                  <Link className="row-title" href={`/projects/${id}/automation/${automation.id}`}>{automation.name}</Link>
                  {!automation.enabled && <span className="badge">Disabled</span>}
                  <div className="row-meta">{explain(automation, names)}</div>
                </div>
                {(editable || automation.enabled) && (
                  <ActionButton key={String(automation.enabled)}
                    action={setAutomationEnabled.bind(null, id, automation.id ?? "", !automation.enabled)}>
                    {automation.enabled ? "Disable" : "Enable"}
                  </ActionButton>
                )}
              </li>
            ))}
          </ul>
        </div>
        {editable && (
          <>
            <details className="card creator">
              <summary>New automation: open an incident after a deployment</summary>
              <DraftForm key={id} action={createAutomation} initialKey={randomUUID()} submit="Create automation"
                hidden={{ projectId: id, trigger: "DEPLOYMENT_FINISHED" }}
                fields={[
                  { name: "name", label: "Name", maxLength: 100 },
                  { name: "statuses", label: "When", optional: true, initial: DEPLOYMENT_RESULTS[0].value, options: DEPLOYMENT_RESULTS },
                  { name: "environmentId", label: "Environment", optional: true, options: inAny },
                  { name: "severity", label: "Incident severity", initial: "SEV2", options: SEVERITIES },
                ]} />
            </details>
            <details className="card creator">
              <summary>New automation: add a note to new incidents</summary>
              <DraftForm key={id} action={createAutomation} initialKey={randomUUID()} submit="Create automation"
                hidden={{ projectId: id, trigger: "INCIDENT_OPENED" }}
                fields={[
                  { name: "name", label: "Name", maxLength: 100 },
                  {
                    name: "minSeverity", label: "Incidents of this severity or more severe", optional: true,
                    options: [{ value: "", label: "Any severity" }, ...SEVERITIES],
                  },
                  { name: "note", label: "Note", multiline: true, maxLength: 2000, hint: "Plain text, like who to call or where the guide is." },
                ]} />
            </details>
          </>
        )}
      </section>
    </>
  );
}
