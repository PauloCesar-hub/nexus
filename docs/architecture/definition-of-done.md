# Definition of Done

A feature is not done because "funcionou no meu Mac." It's done when it has:

- [ ] Código
- [ ] Unit tests
- [ ] Integration tests
- [ ] API documentation
- [ ] Logging
- [ ] Metrics
- [ ] Tracing
- [ ] Security consideration
- [ ] Error handling
- [ ] Migration (if it touches schema)
- [ ] Documentation (ADR if it's an architectural decision, `docs/learning/` entry if it taught something worth keeping)
- [ ] CI passing (compile → lint → unit → integration → security scan → build)
- [ ] Performance consideration (does this introduce an N+1, an unbounded query, a missing index?)

Not every box applies to every tiny change (a typo fix doesn't need a
migration), but every box needs to be **consciously checked or consciously
rejected with a reason** — never silently skipped.
