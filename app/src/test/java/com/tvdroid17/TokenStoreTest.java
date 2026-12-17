package com.tvdroid17;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class TokenStoreTest {
    @Test public void typicalReadTokensAreAccepted() {
        assertTrue(TokenStore.isPlausibleToken("eyJhbGciOiJIUzI1NiJ9.eyJhdWQiOiJhYmMifQ.xyz-123"));
        assertTrue(TokenStore.isPlausibleToken("01234567890123456789012345678901"));
        assertTrue(TokenStore.isPlausibleToken("token_with-dots.and_underscores-ok"));
    }

    @Test public void shortEmptyAndNullValuesAreRejected() {
        assertFalse(TokenStore.isPlausibleToken(null));
        assertFalse(TokenStore.isPlausibleToken(""));
        assertFalse(TokenStore.isPlausibleToken("1234567890123456789")); // 19 characters
    }

    @Test public void lengthIsBoundedToFourHundredCharacters() {
        assertTrue(TokenStore.isPlausibleToken(repeat(400)));
        assertFalse(TokenStore.isPlausibleToken(repeat(401)));
    }

    @Test public void whitespaceAndNonAsciiValuesAreRejected() {
        assertFalse(TokenStore.isPlausibleToken("token with spaces inside"));
        assertFalse(TokenStore.isPlausibleToken("token-with-trailing-space "));
        assertFalse(TokenStore.isPlausibleToken("jeton-avec-un-caractère-accentué"));
        assertFalse(TokenStore.isPlausibleToken("eyJ.../with+slash=andplus"));
    }

    private static String repeat(int length) {
        StringBuilder value = new StringBuilder(length);
        for (int i = 0; i < length; i++) value.append('a');
        return value.toString();
    }
}
