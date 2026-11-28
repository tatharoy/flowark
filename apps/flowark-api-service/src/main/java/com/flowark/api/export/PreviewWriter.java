package com.flowark.api.export;

import java.io.Writer;
import java.nio.charset.StandardCharsets;

/** A writer that keeps only what a preview shows: the first and the last part of the script, and its size. */
final class PreviewWriter extends Writer {

    private static final int HEAD_CHARS = 6000;
    private static final int TAIL_CHARS = 1500;

    private final StringBuilder head = new StringBuilder();
    private final StringBuilder tail = new StringBuilder();
    private long bytes;
    private long chars;

    @Override
    public void write(char[] buffer, int offset, int length) {
        String text = new String(buffer, offset, length);
        bytes += text.getBytes(StandardCharsets.UTF_8).length;
        chars += length;
        if (head.length() < HEAD_CHARS) {
            head.append(text, 0, Math.min(length, HEAD_CHARS - head.length()));
        }
        tail.append(text);
        if (tail.length() > TAIL_CHARS * 2) {
            tail.delete(0, tail.length() - TAIL_CHARS);
        }
    }

    @Override
    public void flush() {
        // nothing is buffered
    }

    @Override
    public void close() {
        // nothing to release
    }

    long bytes() {
        return bytes;
    }

    /** The head, cut after its last whole line. */
    String head() {
        String text = head.toString();
        if (chars <= HEAD_CHARS) {
            return text;
        }
        int cut = text.lastIndexOf('\n');
        return cut > 0 ? text.substring(0, cut + 1) : text;
    }

    /** The tail, starting at a whole line. */
    String tail() {
        String text = tail.length() > TAIL_CHARS ? tail.substring(tail.length() - TAIL_CHARS) : tail.toString();
        if (chars <= TAIL_CHARS) {
            return text;
        }
        int cut = text.indexOf('\n');
        return cut >= 0 ? text.substring(cut + 1) : text;
    }

    boolean truncated() {
        return head().length() + tail().length() < chars;
    }
}
