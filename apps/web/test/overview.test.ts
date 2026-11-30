import { describe, expect, it } from "vitest";
import { STATUSES } from "../src/lib/issues";
import { deploymentTone, openTotal, sentence, statusBars, totalText } from "../src/lib/overview";

describe("issues by status", () => {
  const counts = { BACKLOG: 50, TODO: 25, IN_PROGRESS: 0, IN_REVIEW: 0, DONE: 25, CANCELLED: 0 };

  it("draws every status in workflow order, scaled to the largest", () => {
    const bars = statusBars(counts);
    expect(bars.map((bar) => bar.status)).toEqual([...STATUSES]);
    expect(bars.map((bar) => bar.width)).toEqual([100, 50, 0, 0, 50, 0]);
    expect(bars.map((bar) => bar.share)).toEqual([50, 25, 0, 0, 25, 0]);
  });

  it("keeps one issue visible next to very many, and draws nothing for zero", () => {
    const bars = statusBars({ BACKLOG: 100_000, TODO: 1 });
    expect(bars[1].width).toBe(1);
    expect(bars[2].width).toBe(0);
  });

  it("has no NaN when there are no issues or no data", () => {
    for (const none of [{}, undefined]) {
      expect(statusBars(none).every((bar) => bar.count === 0 && bar.width === 0 && bar.share === 0)).toBe(true);
      expect(openTotal(none)).toBe(0);
    }
  });

  it("counts done and cancelled issues as closed", () => {
    expect(openTotal({ ...counts, CANCELLED: 7, IN_REVIEW: 3 })).toBe(78);
  });
});

describe("texts", () => {
  it("shows a partial total as a minimum", () => {
    expect(totalText(1234, true)).toBe("1,234");
    expect(totalText(1234, false)).toBe("1,234+");
  });

  it("reads statuses as words, and treats an unknown one as neutral", () => {
    expect(sentence("ROLLBACK_FAILED")).toBe("Rollback failed");
    expect(sentence(undefined)).toBe("");
    expect(deploymentTone("SUCCEEDED")).toBe("good");
    expect(deploymentTone("ROLLED_BACK")).toBe("bad");
    expect(deploymentTone("BUILDING")).toBe("neutral");
    expect(deploymentTone("SOMETHING_NEW")).toBe("neutral");
  });
});
