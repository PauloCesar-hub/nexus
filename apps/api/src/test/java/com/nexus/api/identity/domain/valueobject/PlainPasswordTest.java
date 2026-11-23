package com.nexus.api.identity.domain.valueobject;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class PlainPasswordTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "s3cret123",
            "Pão de queijo com café!",     // Portuguese accents + spaces inside
            "correct horse battery staple",
            "Пароль-2026",       // Cyrillic
            "密码安全测试一二",  // CJK
            "R$100+50=150€",                     // currency + maths
            "a^b`c~d|e<f>g",                          // modifier/maths symbols
            "éééééééé"   // 8 accented = 16 bytes
    })
    void acceptsOrdinaryPasswordsInAnyScript(String raw) {
        assertThat(PlainPassword.forRegistration(raw).value()).isNotBlank();
    }

    @Test
    void normalisesToNfcSoTheSameVisiblePasswordHasTheSameBytes() {
        String composed = "Café com pão";          // é, ã as single code points
        String decomposed = "Café com pão";       // e + U+0301, a + U+0303

        assertThat(decomposed).isNotEqualTo(composed);
        assertThat(PlainPassword.forRegistration(decomposed).value()).isEqualTo(composed);
        assertThat(PlainPassword.forLogin(decomposed).value()).isEqualTo(composed);
    }

    @Test
    void minimumLengthCountsCharactersAfterNormalisationNotUtf16Units() {
        // "caféabc" is 8 UTF-16 units but only 7 characters once NFC-composed.
        assertThatThrownBy(() -> PlainPassword.forRegistration("caféabc"))
                .isInstanceOf(InvalidPasswordException.class)
                .hasMessageContaining("at least 8");
    }

    @ParameterizedTest
    @CsvSource({
            "72, true",
            "73, false"
    })
    void byteLimitIsBcrypts72Bytes(int asciiLength, boolean accepted) {
        String raw = "aB1!".repeat(20).substring(0, asciiLength);
        if (accepted) {
            assertThat(PlainPassword.forRegistration(raw).exceedsHashingLimit()).isFalse();
        } else {
            assertThatThrownBy(() -> PlainPassword.forRegistration(raw)).hasMessageContaining("72 bytes");
        }
    }

    @Test
    void accentedLettersCountTwoBytesTowardsTheLimit() {
        assertThat(PlainPassword.forRegistration("é".repeat(36)).value()).hasSize(36);   // 72 bytes
        assertThatThrownBy(() -> PlainPassword.forRegistration("é".repeat(37)))           // 74 bytes
                .hasMessageContaining("72 bytes");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "senha😀forte",               // 😀 supplementary-plane emoji
            "senha❤forte",                     // ❤ BMP pictograph, text style
            "senha❤️forte",               // ❤️ with variation selector
            "senha👍🏽ok",       // 👍🏽 skin-tone modifier
            "senha🇧🇷ok",       // 🇧🇷 regional indicators
            "senha1️⃣forte",              // 1️⃣ keycap sequence
            "senha👨‍👩ok", // 👨‍👩 ZWJ sequence
            "senha☀forte",                     // ☀
            "senha©forte",                     // © (pictographic)
            "temperatura30°"                   // ° (other symbol)
    })
    void rejectsEmojiAndPictographs(String raw) {
        assertThatThrownBy(() -> PlainPassword.forRegistration(raw))
                .isInstanceOf(InvalidPasswordException.class)
                .hasMessageContaining("emoji");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "senha​oculta",     // zero-width space (format)
            "senha forte",      // no-break space
            "senha forte",      // em space
            "senha\tforte1",         // tab
            "senha\nforte1",         // newline
            "senha‮forte",      // right-to-left override
            "senhaforte"       // private use
    })
    void rejectsInvisibleControlAndSpecialSpaceCharacters(String raw) {
        assertThatThrownBy(() -> PlainPassword.forRegistration(raw))
                .isInstanceOf(InvalidPasswordException.class)
                .hasMessageContaining("invisible");
    }

    @ParameterizedTest
    @ValueSource(strings = {" senhaforte", "senhaforte ", "  senhaforte  "})
    void rejectsLeadingOrTrailingSpaceInsteadOfSilentlyTrimming(String raw) {
        assertThatThrownBy(() -> PlainPassword.forRegistration(raw))
                .hasMessageContaining("start or end with a space");
    }

    @Test
    void loginOnlyNormalisesSoOldPasswordsKeepWorkingIfThePolicyTightens() {
        // Would be rejected at registration today, must still be comparable at login.
        assertThat(PlainPassword.forLogin("senha😀").value()).isEqualTo("senha😀");
        assertThat(PlainPassword.forLogin("a".repeat(80)).exceedsHashingLimit()).isTrue();
    }

    @Test
    void neverPrintsTheSecret() {
        assertThat(PlainPassword.forRegistration("s3cret123").toString()).doesNotContain("s3cret123");
    }
}
