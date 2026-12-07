import { afterEach, describe, expect, it } from "vitest";
import { wsUrl } from "../src/live";
import { addressFor, MAIN, setSpace, spaceFromAddress, spaceId, validSpace, withSpace } from "../src/space";

// Spaces (tenants): the page shows one organizer's space at a time; the main space keeps every
// address as it was before spaces existed.
describe("spaces", () => {
  afterEach(() => setSpace(MAIN));

  it("accepts only the server's space ids", () => {
    expect(validSpace("dar-class")).toBe(true);
    expect(validSpace("main")).toBe(true);
    expect(validSpace("-dar")).toBe(false);
    expect(validSpace("Dar")).toBe(false);
    expect(validSpace("../x")).toBe(false);
    expect(validSpace("a".repeat(21))).toBe(false);
  });

  it("reads the space from the address, and ignores a malformed one", () => {
    expect(spaceFromAddress("?space=dar-class")).toBe("dar-class");
    expect(spaceFromAddress("")).toBeNull();
    expect(spaceFromAddress("?space=%2E%2E")).toBeNull();
    setSpace("not valid!");
    expect(spaceId()).toBe(MAIN);
  });

  it("names the space in every gateway call, and the main space in none", () => {
    expect(withSpace("/api/round")).toBe("/api/round");
    setSpace("dar-class");
    expect(withSpace("/api/round")).toBe("/api/round?space=dar-class");
    expect(withSpace("/api/record?from=0")).toBe("/api/record?from=0&space=dar-class");
    expect(wsUrl("", { protocol: "https:", host: "x.test" }, 4)).toBe("wss://x.test/live?after=4&space=dar-class");
  });

  it("moves the page to a space and keeps the tab", () => {
    const here = { pathname: "/", search: "?space=old", hash: "#review" };
    expect(addressFor("dar-class", here)).toBe("/?space=dar-class#review");
    expect(addressFor(MAIN, here)).toBe("/#review");
  });
});
