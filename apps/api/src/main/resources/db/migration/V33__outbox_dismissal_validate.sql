-- Second half of V32, in its own transaction: reads and writes continue while rows are checked.
ALTER TABLE outbox_events VALIDATE CONSTRAINT chk_outbox_dismissal;
