-- ROADMAP 9.2 / ADR-045: the trace an event was written in, as a W3C traceparent
-- ("00-<trace id>-<span id>-<flags>"), so its delivery continues that trace -
-- HTTP -> Postgres -> outbox -> RabbitMQ -> worker is ONE trace in Tempo.
-- Null for events written outside a sampled span (older rows, jobs).
ALTER TABLE outbox_events ADD COLUMN trace_parent VARCHAR(55);
