"use client";

import { useState } from "react";
import { findPeople } from "@/lib/people";

const SEARCH_FROM = 10;   // people; a shorter list is faster to read than to search

/**
 * The assignee field of the issue editor, with a search when there are many people. The search has
 * no name and is outside the form, so it is never sent, and Enter in it saves nothing.
 */
export function AssigneeSelect({ form, people, initial, missing }: {
  form: string; people: { id: string; name: string }[]; initial: string; missing: string[];
}) {
  const [value, setValue] = useState(initial);
  const [search, setSearch] = useState("");
  const shown = findPeople(people, search, value);
  const found = findPeople(people, search, "").length;

  return (
    <div className="assignee">
      <label>
        Assignee
        <select name="assigneeId" form={form} value={value} onChange={(event) => setValue(event.target.value)}>
          <option value="">No one</option>
          {shown.map((person) => <option key={person.id} value={person.id}>{person.name}</option>)}
          {missing.map((person) => <option key={person} value={person}>Someone</option>)}
        </select>
      </label>
      {people.length > SEARCH_FROM && (
        <>
          <input type="search" value={search} placeholder="Find a person" aria-label="Find a person to assign"
            autoComplete="off" onChange={(event) => setSearch(event.target.value)} />
          <span className="muted" role="status">
            {search.trim() && (found === 1 ? "1 person in the list" : `${found} people in the list`)}
          </span>
        </>
      )}
    </div>
  );
}
