package com.tvdroid17;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class TokenStoreTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    @Test public void tokenFileIsTrimmedAndRead() throws Exception {
        File file = temporary.newFile("tmdb-token.txt");
        String token = "eyJhbGciOiJIUzI1NiJ9.eyJhdWQiOiJhYmMifQ.xyz-123";
        Files.write(file.toPath(), ("  \n" + token + " \r\n").getBytes(StandardCharsets.UTF_8));
        assertEquals(token, new TokenStore(file).token());
        assertTrue(new TokenStore(file).isConfigured());
    }

    @Test public void oversizedOrEmptyTokenFileIsIgnored() throws Exception {
        String token = "a".repeat(1025);
        File big = temporary.newFile("big.txt");
        Files.write(big.toPath(), token.getBytes(StandardCharsets.UTF_8));
        assertEquals("", new TokenStore(big).token());

        File empty = temporary.newFile("empty.txt");
        Files.write(empty.toPath(), new byte[0]);
        assertEquals("", new TokenStore(empty).token());
    }

    @Test public void implausibleFileFallsThroughToTheNextCandidate() throws Exception {
        String token = "01234567890123456789012345678901";
        File first = temporary.newFile("first.txt");
        Files.write(first.toPath(), "not a token!".getBytes(StandardCharsets.UTF_8));
        File second = temporary.newFile("second.txt");
        Files.write(second.toPath(), token.getBytes(StandardCharsets.UTF_8));
        assertEquals(token, new TokenStore(first, second).token());
    }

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
