import { describe, expect, it } from "vitest";
import { parseTeamFeedback } from "../src/api";

describe("a team's feedback answer", () => {
  it("reads the approved digests next to the evaluations", () => {
    const fb = parseTeamFeedback({
      teamId: "team-01",
      evaluations: [],
      digests: [{ roundId: "R1", sentences: ["The demo works.", "The README needs setup steps."] }],
    });
    expect(fb.digests).toEqual([{ roundId: "R1", sentences: ["The demo works.", "The README needs setup steps."] }]);
  });

  it("leaves out a digest of the wrong shape and accepts an answer without digests", () => {
    expect(parseTeamFeedback({ teamId: "t", evaluations: [], digests: [5, { roundId: "R1", sentences: [7, " "] }] }).digests).toEqual([]);
    expect(parseTeamFeedback({ teamId: "t", evaluations: [] }).digests).toEqual([]);
  });

  it("refuses an answer that is not an object", () => {
    expect(() => parseTeamFeedback("nope")).toThrow("The feedback answer is not readable.");
  });
});
