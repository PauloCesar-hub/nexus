/** The stored form (RepositoryUrl in the API, ADR-074): two path segments, or more on GitLab. */
const STORED = /^https:\/\/([a-z0-9-]+(?:\.[a-z0-9-]+)+)\/(\.?[A-Za-z0-9_][A-Za-z0-9._-]*(?:\/\.?[A-Za-z0-9_][A-Za-z0-9._-]*)+)$/;

export type CloneCommands = { url: string; https: string; ssh: string; cli: string | null };

/**
 * The commands that clone a repository, or null. People paste them into a TERMINAL, so the address
 * is checked here again, although the API only stores safe ones.
 */
export function cloneCommands(url: string | null | undefined): CloneCommands | null {
  const match = url && url.length <= 300 ? STORED.exec(url) : null;
  if (!match || match[1].split(".").some((part) => part.startsWith("-"))) return null;
  const [, host, path] = match;
  return {
    url: match[0],
    https: `git clone https://${host}/${path}.git`,
    ssh: `git clone git@${host}:${path}.git`,
    cli: host === "github.com" && path.split("/").length === 2 ? `gh repo clone ${path}` : null,
  };
}

/** "owner/name" for a GitHub repository, for the import instructions. */
export function githubName(url: string | null | undefined): string | null {
  return cloneCommands(url)?.cli ? cloneCommands(url)!.url.slice("https://github.com/".length) : null;
}
