/** The API enforces the rules (ADR-007); this only explains them. Nothing here trims or changes the password. */
export function NewPasswordFields() {
  return (
    <>
      <label>
        Password <input name="password" type="password" autoComplete="new-password" required maxLength={256}
          aria-describedby="password-rules" />
      </label>
      <p id="password-rules" className="muted">
        At least 8 characters and at most 72 bytes (accented letters use 2 or more). No emoji, and no space at
        the start or end.
      </p>
      <label>
        Repeat the password <input name="confirmation" type="password" autoComplete="new-password" required
          maxLength={256} />
      </label>
    </>
  );
}
