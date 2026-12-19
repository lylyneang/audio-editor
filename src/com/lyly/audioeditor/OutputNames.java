package com.lyly.audioeditor;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Output file naming and safe writing (pure Java, JVM-tested).
 *
 * Names keep Khmer / any Unicode: only characters that are illegal
 * in a file name (path separators, control chars, &lt; &gt; : " | ? *)
 * are replaced. Long names are truncated on a code-point boundary
 * so the whole name fits a byte budget (ext4 limit is 255 bytes;
 * we stay well under it to leave room for a unique suffix).
 *
 * Writing is atomic and never overwrites: data goes to a temp file
 * in the same folder first, then is renamed to a unique target
 * ("name (2).mp3" if "name.mp3" already exists). A failed write
 * deletes only the temp file — a previous good file with the same
 * name is never touched.
 */
public final class OutputNames {
    /** Max UTF-8 bytes for a whole file name incl. extension. */
    static final int MAX_NAME_BYTES = 180;

    private OutputNames() { }

    public interface Writer {
        void write(File tempFile) throws Exception;
    }

    /**
     * Clean a user-typed name and make sure it ends with ext
     * (e.g. ".mp3"). Returns "" if nothing usable remains, so the
     * caller can fall back to an automatic name.
     */
    public static String sanitize(String custom, String ext) {
        if (custom == null) return "";
        String e = ext == null ? "" : ext;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < custom.length(); i++) {
            char c = custom.charAt(i);
            if (c < 0x20 || c == 0x7F || c == '/' || c == '\\'
                    || c == '<' || c == '>' || c == ':' || c == '"'
                    || c == '|' || c == '?' || c == '*') {
                sb.append('_');
            } else {
                sb.append(c);
            }
        }
        String name = sb.toString().trim();
        // Trailing dots/spaces are stripped by some filesystems.
        while (name.endsWith(".") || name.endsWith(" ")) {
            name = name.substring(0, name.length() - 1);
        }
        // A name that is only dots/underscores/spaces is not a name.
        boolean usable = false;
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c != '.' && c != '_' && c != ' ' && c != '-') {
                usable = true;
                break;
            }
        }
        if (!usable) return "";
        if (!e.isEmpty()
                && !name.toLowerCase(Locale.US).endsWith(e.toLowerCase(Locale.US))) {
            name += e;
        }
        return truncate(name, e);
    }

    /** Strip only the final occurrence of ext (case-insensitive). */
    public static String stripExtension(String name, String ext) {
        if (name == null) return "";
        if (ext == null || ext.isEmpty()) return name;
        if (name.toLowerCase(Locale.US)
                .endsWith(ext.toLowerCase(Locale.US))) {
            return name.substring(0, name.length() - ext.length());
        }
        return name;
    }

    /** Extension incl. dot of a file name, or "" if none. */
    static String extensionOf(String name) {
        if (name == null) return "";
        int dot = name.lastIndexOf('.');
        if (dot <= 0 || dot == name.length() - 1) return "";
        return name.substring(dot);
    }

    /**
     * Truncate name (keeping ext at the end) to MAX_NAME_BYTES
     * UTF-8 bytes, cutting on a code-point boundary and dropping
     * any trailing combining marks left orphaned by the cut.
     */
    public static String truncate(String name, String ext) {
        String e = ext == null ? "" : ext;
        String base = stripExtension(name, e);
        int budget = MAX_NAME_BYTES
                - e.getBytes(StandardCharsets.UTF_8).length;
        if (base.getBytes(StandardCharsets.UTF_8).length <= budget) {
            return base + e;
        }
        StringBuilder sb = new StringBuilder();
        int bytes = 0;
        for (int i = 0; i < base.length();) {
            int cp = base.codePointAt(i);
            int cpBytes = new String(Character.toChars(cp))
                    .getBytes(StandardCharsets.UTF_8).length;
            if (bytes + cpBytes > budget) break;
            sb.appendCodePoint(cp);
            bytes += cpBytes;
            i += Character.charCount(cp);
        }
        String cut = sb.toString();
        // Drop trailing combining marks (e.g. Khmer vowel signs)
        // whose base character was cut away, plus trailing space/dot.
        while (!cut.isEmpty()) {
            int cp = cut.codePointBefore(cut.length());
            int type = Character.getType(cp);
            if (type == Character.NON_SPACING_MARK
                    || type == Character.COMBINING_SPACING_MARK
                    || type == Character.ENCLOSING_MARK
                    || cp == ' ' || cp == '.') {
                cut = cut.substring(0,
                        cut.length() - Character.charCount(cp));
            } else {
                break;
            }
        }
        if (cut.isEmpty()) cut = "audio";
        return cut + e;
    }

    /**
     * First non-existing file for name in dir: name itself, or
     * "base (2).ext", "base (3).ext", ... Never returns a file
     * that already exists (no silent overwrite).
     */
    public static File uniqueFile(File dir, String name) {
        String ext = extensionOf(name);
        String base = stripExtension(name, ext);
        File f = new File(dir, truncate(base, ext));
        if (!f.exists()) return f;
        for (int i = 2; i < 100000; i++) {
            String suffix = " (" + i + ")";
            String candidate = truncate(base + suffix, ext);
            // truncate may have eaten the suffix on very long
            // names; rebuild with a shorter base if so.
            if (!candidate.endsWith(suffix + ext)) {
                int keep = Math.max(1, MAX_NAME_BYTES
                        - (suffix + ext).getBytes(StandardCharsets.UTF_8).length);
                String shortBase = truncate(base, "");
                while (shortBase.getBytes(StandardCharsets.UTF_8).length > keep
                        && !shortBase.isEmpty()) {
                    shortBase = shortBase.substring(0, shortBase.length() - 1);
                }
                candidate = shortBase + suffix + ext;
            }
            f = new File(dir, candidate);
            if (!f.exists()) return f;
        }
        return f;
    }

    /**
     * Write via a temp file in the target folder, then rename to a
     * unique target. On any failure the temp file is deleted and
     * existing files are untouched. Returns the final file.
     */
    public static File writeUnique(File target, Writer writer)
            throws Exception {
        File dir = target.getAbsoluteFile().getParentFile();
        if (dir != null && !dir.exists()) dir.mkdirs();
        File temp = File.createTempFile(".tmp-", ".part", dir);
        try {
            writer.write(temp);
            if (!temp.exists() || temp.length() == 0) {
                throw new IOException("empty output");
            }
            File dest = uniqueFile(dir, target.getName());
            if (!temp.renameTo(dest)) {
                throw new IOException("rename failed");
            }
            return dest;
        } catch (Throwable t) {
            try {
                if (temp.exists()) temp.delete();
            } catch (Throwable ignored) {
            }
            if (t instanceof Exception) throw (Exception) t;
            throw new IOException(String.valueOf(t.getMessage()));
        }
    }

    /** Move an already-written temp file to a unique target. */
    public static File moveUnique(File temp, File target)
            throws IOException {
        File dir = target.getAbsoluteFile().getParentFile();
        if (dir != null && !dir.exists()) dir.mkdirs();
        File dest = uniqueFile(dir, target.getName());
        if (!temp.renameTo(dest)) {
            throw new IOException("rename failed");
        }
        return dest;
    }
}
