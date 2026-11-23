package com.nexus.api.identity.domain.valueobject;

import java.nio.charset.StandardCharsets;
import java.text.Normalizer;

/**
 * A user-supplied password, before hashing (ROADMAP 1.5, ADR-007).
 *
 * <p><b>Always NFC-normalised.</b> "é" can arrive as one code point (U+00E9)
 * or as "e" + combining accent (U+0065 U+0301) depending on the device; they
 * look identical but hash differently, which locks people out when they
 * switch keyboards. Registration and login both normalise, so the same
 * visible password always produces the same bytes.
 *
 * <p><b>Registration policy</b> ({@link #forRegistration}), checked after
 * normalisation:
 * <ul>
 *   <li>at least {@value #MIN_CODE_POINTS} characters (code points, not UTF-16 units);</li>
 *   <li>at most {@value #MAX_BYTES} bytes of UTF-8 - BCrypt ignores everything
 *       after byte 72, so a longer password would be silently truncated
 *       (accented letters take 2 bytes, so the character limit depends on
 *       the text - the error message says so);</li>
 *   <li>no emoji or pictographic symbols (owner decision, ADR-007: emoji
 *       carry invisible variation selectors, joiners and skin-tone modifiers
 *       that differ between devices - a recurring "my password doesn't work"
 *       bug source);</li>
 *   <li>no invisible/control/format characters and no whitespace other than
 *       the plain space (U+0020) - no-break spaces and zero-width characters
 *       sneak in through copy-paste;</li>
 *   <li>no leading or trailing space (also a copy-paste artefact; we reject
 *       rather than silently trim, so what the user typed is what is stored).</li>
 * </ul>
 * Letters of any script, digits, punctuation, maths and currency symbols and
 * accents are all fine.
 *
 * <p><b>Login</b> ({@link #forLogin}) only normalises: the policy may tighten
 * over time and existing users must still be able to sign in.
 */
public final class PlainPassword {

    public static final int MIN_CODE_POINTS = 8;
    public static final int MAX_BYTES = 72;

    private final String value;

    private PlainPassword(String value) {
        this.value = value;
    }

    public static PlainPassword forRegistration(String raw) {
        PlainPassword password = normalise(raw);
        password.enforceRegistrationPolicy();
        return password;
    }

    public static PlainPassword forLogin(String raw) {
        return normalise(raw);
    }

    /** True if BCrypt would truncate this input - such a login can never be legitimate. */
    public boolean exceedsHashingLimit() {
        return value.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES;
    }

    /** The normalised password, for the hasher only. Never log it. */
    public String value() {
        return value;
    }

    @Override
    public String toString() {
        return "PlainPassword[redacted]";
    }

    private static PlainPassword normalise(String raw) {
        if (raw == null) {
            throw new InvalidPasswordException("Password is required.");
        }
        return new PlainPassword(Normalizer.normalize(raw, Normalizer.Form.NFC));
    }

    private void enforceRegistrationPolicy() {
        if (value.codePointCount(0, value.length()) < MIN_CODE_POINTS) {
            throw new InvalidPasswordException("Password must be at least " + MIN_CODE_POINTS + " characters.");
        }
        if (exceedsHashingLimit()) {
            throw new InvalidPasswordException("Password is too long: at most " + MAX_BYTES
                    + " bytes (accented letters count as 2, so the character limit depends on the text).");
        }
        if (value.startsWith(" ") || value.endsWith(" ")) {
            throw new InvalidPasswordException("Password must not start or end with a space.");
        }
        value.codePoints().forEach(PlainPassword::checkCharacter);
    }

    private static void checkCharacter(int cp) {
        // OTHER_SYMBOL is where emoji live; it also holds pictographs like
        // the degree sign - same user-facing reason either way.
        if (isEmojiRelated(cp) || Character.getType(cp) == Character.OTHER_SYMBOL) {
            throw new InvalidPasswordException("Password must not contain emoji or pictographic symbols.");
        }
        if (cp == ' ') {
            return;
        }
        if (!isAllowedCategory(Character.getType(cp))) {
            throw new InvalidPasswordException(
                    "Password must not contain invisible, control or special space characters.");
        }
    }

    private static boolean isEmojiRelated(int cp) {
        return Character.isExtendedPictographic(cp)           // 😀 ❤ ☀ © ™ and future emoji ranges
                || Character.isEmojiPresentation(cp)          // incl. regional indicators (flags)
                || Character.isEmojiModifier(cp)              // skin tones
                || (cp >= 0xFE00 && cp <= 0xFE0F)             // variation selectors (❤ vs ❤️)
                || (cp >= 0xE0100 && cp <= 0xE01EF)           // variation selectors supplement
                || cp == 0x20E3                               // combining keycap (1️⃣)
                || cp == 0x200D;                              // zero-width joiner (👨‍👩‍👧)
    }

    /** Allowlist by Unicode category; everything not listed is rejected. */
    private static boolean isAllowedCategory(int type) {
        return switch (type) {
            case Character.UPPERCASE_LETTER, Character.LOWERCASE_LETTER, Character.TITLECASE_LETTER,
                    Character.MODIFIER_LETTER, Character.OTHER_LETTER,
                    Character.NON_SPACING_MARK, Character.COMBINING_SPACING_MARK,
                    Character.DECIMAL_DIGIT_NUMBER, Character.LETTER_NUMBER, Character.OTHER_NUMBER,
                    Character.CONNECTOR_PUNCTUATION, Character.DASH_PUNCTUATION,
                    Character.START_PUNCTUATION, Character.END_PUNCTUATION,
                    Character.INITIAL_QUOTE_PUNCTUATION, Character.FINAL_QUOTE_PUNCTUATION,
                    Character.OTHER_PUNCTUATION,
                    Character.MATH_SYMBOL, Character.CURRENCY_SYMBOL, Character.MODIFIER_SYMBOL -> true;
            default -> false; // controls, format (ZWSP, bidi), separators (NBSP), private use, unassigned...
        };
    }
}
