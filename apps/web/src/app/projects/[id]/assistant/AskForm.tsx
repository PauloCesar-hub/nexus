"use client";

import { useEffect, useRef, useState } from "react";

type Exchange = { question: string; answer?: string; tools?: string[]; error?: string };

/**
 * Questions and answers stay in this page only: nothing is stored. An answer comes from a model
 * that read text written by other people, so it is shown as PLAIN TEXT: never HTML, never links,
 * and nothing in it is ever loaded (ADR-055).
 */
export function AskForm({ projectId }: { projectId: string }) {
  const [question, setQuestion] = useState("");
  const [exchanges, setExchanges] = useState<Exchange[]>([]);
  const [waiting, setWaiting] = useState(false);
  const request = useRef<AbortController | null>(null);
  useEffect(() => () => request.current?.abort(), []);

  async function ask() {
    const asked = question;
    const controller = new AbortController();
    request.current = controller;
    setWaiting(true);
    let exchange: Exchange;
    try {
      const response = await fetch(`/projects/${projectId}/assistant/ask`, {
        method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ question: asked }),
        signal: controller.signal,
      });
      const body = await response.json();
      exchange = response.ok
        ? { question: asked, answer: String(body.answer ?? ""), tools: Array.isArray(body.tools) ? body.tools.map(String) : [] }
        : { question: asked, error: String(body.error ?? "Something went wrong. Try again.") };
    } catch {
      exchange = {
        question: asked,
        error: controller.signal.aborted ? "You stopped waiting for this answer." : "Something went wrong. Reload the page and try again.",
      };
    }
    setExchanges((current) => [...current, exchange]);
    setWaiting(false);
    if (!exchange.error) setQuestion("");
  }

  return (
    <div className="assistant">
      <div aria-live="polite">
        {exchanges.map((exchange, index) => (
          <article key={index} className="post">
            <div className="post-head"><strong>You asked</strong></div>
            <div className="post-body">{exchange.question}</div>
            <div className="post-head"><strong>Assistant</strong></div>
            {exchange.error
              ? <p className="panel-text error" role="alert">{exchange.error}</p>
              : <div className="post-body answer">{exchange.answer || "No answer."}</div>}
            {exchange.tools && exchange.tools.length > 0 && (
              <div className="answer-tools muted">It looked at: {[...new Set(exchange.tools)].join(", ")}</div>
            )}
          </article>
        ))}
      </div>
      <form className="card" onSubmit={(event) => {
        event.preventDefault();
        void ask();
      }}>
        <label>
          Your question
          <textarea name="question" required maxLength={2000} value={question} disabled={waiting}
            placeholder="Which issues are in review?" onChange={(event) => setQuestion(event.target.value)} />
        </label>
        <span className="action">
          <button type="submit" disabled={waiting || !question.trim()}>{waiting ? "Thinking..." : "Ask"}</button>
          {waiting && (
            <button type="button" className="secondary" onClick={() => request.current?.abort()}>Stop waiting</button>
          )}
        </span>
      </form>
    </div>
  );
}
