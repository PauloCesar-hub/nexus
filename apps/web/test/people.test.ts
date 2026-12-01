import { describe, expect, it } from "vitest";
import { findPeople } from "../src/lib/people";

const people = [
  { id: "1", name: "João Araújo" }, { id: "2", name: "Ana Conceição" }, { id: "3", name: "Joana Barros" },
];
const ids = (search: string, keep = "") => findPeople(people, search, keep).map((person) => person.id);

describe("finding a person", () => {
  it.each([
    ["joao", ["1"]], ["JOÃO", ["1"]], ["joa\u0303o", ["1"]], ["conceicao", ["2"]], ["jo", ["1", "3"]], ["barros jo", ["3"]],
    ["  ", ["1", "2", "3"]], ["zzz", []], [".*", []],
  ])("%j finds %j", (search, expected) => expect(ids(search)).toEqual(expected));

  it("always keeps the chosen person, in the same place", () => {
    expect(ids("zzz", "2")).toEqual(["2"]);
    expect(ids("jo", "2")).toEqual(["1", "2", "3"]);
    expect(ids("zzz", "someone-else")).toEqual([]);
  });
});
