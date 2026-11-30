import { describe, expect, it } from "vitest";
import { changedFields, clashingFields, type IssueFields } from "../src/lib/conflict";

const base: IssueFields = { title: "Login slow", description: "9 s", priority: "LOW", status: "TODO", assigneeId: "" };

describe("409 conflict UX", () => {
  it("sends only what the user changed", () => {
    expect(changedFields(base, { ...base, title: "Login very slow" })).toEqual({ title: "Login very slow" });
    expect(changedFields(base, base)).toEqual({});
  });

  it("flags a field both people changed to different values", () => {
    const current = { ...base, title: "Login slow on staging" };
    expect(clashingFields(base, current, { title: "Login very slow" })).toEqual(["title"]);
  });

  it("does not flag fields only one side changed, or changed to the same value", () => {
    const current = { ...base, priority: "HIGH", title: "Same" };
    expect(clashingFields(base, current, { description: "12 s", title: "Same" })).toEqual([]);
  });
});
