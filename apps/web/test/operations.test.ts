import { beforeEach, describe, expect, it, vi } from "vitest";
import { createAlertRule, createAutomation, setAutomationEnabled } from "../src/app/projects/[id]/automation/actions";
import { requestDeployment, updateEnvironment } from "../src/app/projects/[id]/environments/actions";
import { addIncidentNote, changeIncidentStatus } from "../src/app/projects/[id]/incidents/actions";
import { comparatorSymbol, DEPLOYMENT_RESULTS, isFinished, numberFrom } from "../src/lib/operations";

const { api, refresh } = vi.hoisted(() => ({ api: { GET: vi.fn(), POST: vi.fn(), PATCH: vi.fn() }, refresh: vi.fn() }));
vi.mock("@/server/session", () => ({ signedInApi: () => Promise.resolve(api) }));
vi.mock("next/navigation", () => ({ redirect: (path: string) => { throw new Error("to " + path); } }));
vi.mock("next/cache", () => ({ refresh }));

const created = (data: object = { id: "new" }) => ({ response: { ok: true, status: 201 }, data });
const formOf = (fields: Record<string, string>) => {
  const form = new FormData();
  for (const [name, value] of Object.entries({ projectId: "p", requestKey: "k:1", ...fields })) form.set(name, value);
  return form;
};
const bodyOf = () => api.POST.mock.lastCall![1].body;

beforeEach(() => [...Object.values(api), refresh].forEach((mock) => mock.mockReset()));

describe("automations", () => {
  it("send only the fields of their own trigger", async () => {
    api.POST.mockResolvedValue(created());
    const everything = { name: "n", severity: "SEV1", statuses: "FAILED,ROLLED_BACK", environmentId: "e", minSeverity: "SEV2", note: "x" };
    await createAutomation({ error: null }, formOf({ ...everything, trigger: "DEPLOYMENT_FINISHED" }));
    expect(bodyOf()).toEqual({
      name: "n", trigger: "DEPLOYMENT_FINISHED", severity: "SEV1", statuses: ["FAILED", "ROLLED_BACK"], environmentId: "e",
    });
    await createAutomation({ error: null }, formOf({ ...everything, trigger: "INCIDENT_OPENED" }));
    expect(bodyOf()).toEqual({ name: "n", trigger: "INCIDENT_OPENED", minSeverity: "SEV2", note: "x" });
  });

  it("send no status for 'any result', and only final ones otherwise", async () => {
    api.POST.mockResolvedValue(created());
    await createAutomation({ error: null }, formOf({ name: "n", trigger: "DEPLOYMENT_FINISHED", statuses: "" }));
    expect(bodyOf().statuses).toEqual([]);
    for (const { value } of DEPLOYMENT_RESULTS) {
      expect(value.split(",").filter(Boolean).every(isFinished)).toBe(true);
    }
  });

  it("are turned on and off without an Idempotency-Key", async () => {
    api.POST.mockResolvedValue(created());
    await setAutomationEnabled("p", "a", true);
    await setAutomationEnabled("p", "a", false);
    expect(api.POST.mock.calls.map((call) => call[0].split("/").pop())).toEqual(["enable", "disable"]);
    expect(JSON.stringify(api.POST.mock.calls)).not.toContain("Idempotency-Key");
  });
});

describe("alert rules", () => {
  it("never turn an empty or wrong threshold into a number", async () => {
    for (const threshold of ["", "  ", "abc", "1e999"]) {
      expect((await createAlertRule({ error: null }, formOf({ threshold }))).error).toContain("must be a number");
    }
    expect(api.POST).not.toHaveBeenCalled();
    api.POST.mockResolvedValue(created());
    await createAlertRule({ error: null }, formOf({ metric: "m", comparator: "GT", threshold: "0", severity: "SEV1" }));
    expect(bodyOf()).toMatchObject({ threshold: 0, environmentId: undefined });
  });

  it("read numbers and symbols", () => {
    expect([numberFrom("-2.5"), numberFrom(null), numberFrom("0")]).toEqual([-2.5, null, 0]);
    expect([comparatorSymbol("LTE"), comparatorSymbol("NEW"), comparatorSymbol(undefined)]).toEqual(["<=", "NEW", ""]);
  });
});

describe("versions and keys", () => {
  it("changes are conditioned on the version on screen, 0 included", async () => {
    api.PATCH.mockResolvedValue(created());
    api.POST.mockResolvedValue(created());
    expect(await updateEnvironment("p", "e", 0, formOf({ name: " x ", tier: "STAGING" }))).toBeNull();
    expect(api.PATCH.mock.lastCall![1].body).toEqual({ name: "x", tier: "STAGING", expectedVersion: 0 });
    expect(await changeIncidentStatus("p", "i", "ACKNOWLEDGED", 0)).toBeNull();
    expect(bodyOf()).toEqual({ status: "ACKNOWLEDGED", expectedVersion: 0 });
  });

  it("a new deployment and a note keep their key, so a lost answer cannot repeat them", async () => {
    api.POST.mockRejectedValueOnce(new Error("lost"));
    const form = formOf({ environmentId: "e", release: "1.0" });
    expect((await requestDeployment({ error: null }, form)).error).toContain("same details");
    api.POST.mockResolvedValue(created());
    await expect(requestDeployment({ error: null }, form)).rejects.toThrow("to /projects/p/deployments/new");
    expect(api.POST.mock.calls[0]).toEqual(api.POST.mock.calls[1]);

    expect(await addIncidentNote({ error: null }, formOf({ incidentId: "i", text: " as typed\n" })))
      .toEqual({ error: null, done: "Note added." });
    expect(api.POST.mock.lastCall![1]).toMatchObject({ headers: { "Idempotency-Key": "k:1" }, body: { text: " as typed\n" } });
  });

  it("sends no blank note", async () => {
    expect((await addIncidentNote({ error: null }, formOf({ incidentId: "i", text: " \n" }))).error).toBeTruthy();
    expect(api.POST).not.toHaveBeenCalled();
  });
});
