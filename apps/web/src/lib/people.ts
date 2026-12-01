/** For searching names: case and accents do not matter ("joao" finds "João"). */
export function plainText(text: string): string {
  return text.normalize("NFD").replace(/\p{M}/gu, "").toLowerCase();
}

/**
 * The people whose name contains every word of the search. `keep` is always in the result: a
 * select that loses its chosen option would silently submit another person.
 */
export function findPeople<T extends { id: string; name: string }>(people: T[], search: string, keep: string): T[] {
  const words = plainText(search).split(/\s+/).filter(Boolean);
  return people.filter((person) => {
    const name = plainText(person.name);
    return person.id === keep || words.every((word) => name.includes(word));
  });
}
