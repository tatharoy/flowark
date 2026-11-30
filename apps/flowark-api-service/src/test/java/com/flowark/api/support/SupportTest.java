package com.flowark.api.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class SupportTest {

    @Test
    void shouldStripHtmlTagsAndControlCharacters() {
        assertThat(TextSanitizer.clean("  <b>Pay</b><script>x</script>\u0007ment ")).isEqualTo("Payxment");
    }

    @Test
    void shouldReturnNullForBlankOrTagOnlyText() {
        assertThat(TextSanitizer.clean(null)).isNull();
        assertThat(TextSanitizer.clean("   ")).isNull();
        assertThat(TextSanitizer.clean("<br/>")).isNull();
    }

    @Test
    void shouldKeepNewlinesAndTabs() {
        assertThat(TextSanitizer.clean("a\nb\tc")).isEqualTo("a\nb\tc");
    }

    @Test
    void shouldEncryptAndDecryptSecrets() {
        SecretCipher cipher = new SecretCipher("test-secret");
        String encrypted = cipher.encrypt("sk-very-secret");
        assertThat(encrypted).doesNotContain("sk-very-secret");
        assertThat(cipher.decrypt(encrypted)).isEqualTo("sk-very-secret");
        assertThat(cipher.encrypt("sk-very-secret")).isNotEqualTo(encrypted);
    }

    @Test
    void shouldFailToDecryptWithAnotherKeyOrTamperedData() {
        String encrypted = new SecretCipher("one").encrypt("value");
        assertThatThrownBy(() -> new SecretCipher("two").decrypt(encrypted)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new SecretCipher("one").decrypt("AAAA")).isInstanceOf(RuntimeException.class);
        assertThat(new SecretCipher("one").encrypt(null)).isNull();
        assertThat(new SecretCipher("one").decrypt(null)).isNull();
    }
}
