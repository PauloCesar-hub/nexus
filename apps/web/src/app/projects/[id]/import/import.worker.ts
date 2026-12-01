import { decodeFile, fromTable, guessMapping, isGitLabCsv, parseFile, type Mapping, type Parsed, type Table } from "@/lib/importer";

export type ParseRequest = { file: File } | { mapping: Mapping; origin: string };
export type ParseReply = Exclude<Parsed, Table> | {
  kind: "columns";
  headers: string[];
  rowCount: number;
  gitLab: boolean;
  mapping: Mapping;
};

let table: Table | undefined;
self.onmessage = async ({ data }: MessageEvent<ParseRequest>) => {
  const reply = (result: ParseReply) => self.postMessage(result);
  try {
    if ("file" in data) {
      table = undefined;
      const text = decodeFile(new Uint8Array(await data.file.arrayBuffer()));
      if (text === null) {
        reply({ kind: "error", error: "Save this file as UTF-8 and choose it again. Otherwise accents would be wrong." });
        return;
      }
      const parsed = parseFile(text);
      if (parsed.kind === "table") {
        table = parsed;
        reply({ kind: "columns", headers: table.headers, rowCount: table.rows.length,
          gitLab: isGitLabCsv(table), mapping: guessMapping(table) });
      } else reply(parsed);
    } else if (table) {
      reply(fromTable(table, data.mapping, data.origin));
    }
  } catch {
    reply({ kind: "error", error: "This file could not be read. Choose it again." });
  }
};
