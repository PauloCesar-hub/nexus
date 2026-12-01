"use client";

import { useState } from "react";
import type { CloneCommands } from "@/lib/repository";
import { Icon } from "./icons";

/** Clone commands for the project's repository. The code itself stays where it is hosted. */
export function CodeButton({ commands }: { commands: CloneCommands }) {
  const options = [
    { name: "HTTPS", command: commands.https },
    { name: "SSH", command: commands.ssh },
    ...(commands.cli ? [{ name: "GitHub CLI", command: commands.cli }] : []),
  ];
  const [copied, setCopied] = useState("");

  async function copy(name: string, command: string) {
    try {
      await navigator.clipboard.writeText(command);
      setCopied(`${name} command copied.`);
    } catch {   // no permission, or plain HTTP on another machine
      setCopied("Your browser did not allow copying. Select the command and copy it.");
    }
  }

  return (
    <details className="code-menu">
      <summary className="button secondary"><Icon name="code" />Code</summary>
      <div className="code-panel">
        {options.map(({ name, command }) => (
          <div key={name} className="code-option">
            <strong>{name}</strong>
            <span className="code-line">
              <code>{command}</code>
              <button type="button" className="secondary" aria-label={`Copy the ${name} command`}
                onClick={() => void copy(name, command)}>Copy</button>
            </span>
          </div>
        ))}
        <p className="muted" role="status">{copied}</p>
        <a href={commands.url} rel="noopener noreferrer" target="_blank">Open the repository</a>
      </div>
    </details>
  );
}
