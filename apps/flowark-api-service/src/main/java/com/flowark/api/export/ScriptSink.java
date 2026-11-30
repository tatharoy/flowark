package com.flowark.api.export;

import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** Writes the script and hashes what it writes, so the last line can carry the checksum of everything above it. */
final class ScriptSink {

    private final Writer out;
    private final MessageDigest digest;

    ScriptSink(Writer out) {
        this.out = out;
        try {
            this.digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is part of every Java runtime", e);
        }
    }

    void line(String text) throws IOException {
        append(text + "\n");
    }

    void blank() throws IOException {
        append("\n");
    }

    void append(String text) throws IOException {
        digest.update(text.getBytes(StandardCharsets.UTF_8));
        out.write(text);
    }

    /** The checksum of all that was written so far. Writing after this call is not hashed again. */
    String checksum() {
        return HexFormat.of().formatHex(digest.digest());
    }

    /** Writes a line that is not part of the checksum (the line that holds it). */
    void unhashedLine(String text) throws IOException {
        out.write(text + "\n");
        out.flush();
    }
}
