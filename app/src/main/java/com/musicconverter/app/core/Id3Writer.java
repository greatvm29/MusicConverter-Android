package com.musicconverter.app.core;

import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

/**
 * Writes an ID3v2.3 tag (UTF-16 text, which is what Poweramp and most Android players
 * handle best) at the start of an MP3, replacing any ID3v2 tag already there.
 *
 * Frames written: TIT2 title, TPE1 artist, TPE2 album artist, TALB album, TCON genre,
 * USLT lyrics (plain text, or LRC text with [mm:ss.xx] stamps), APIC front cover.
 */
public final class Id3Writer {

    private Id3Writer() {}

    public static final class Tags {
        public String title = "";
        public String artist = "";
        public String albumArtist = "";
        public String album = "";
        public String genre = "";
        /** Text for the USLT frame: plain lyrics, or LRC text for synchronized lyrics. */
        public String lyrics = "";
        /** 3-letter ISO 639-2 language code for the lyrics frame. */
        public String lyricsLanguage = "eng";
        /** JPEG bytes of the front cover, or null. */
        public byte[] coverJpeg = null;
    }

    /** Returns [new tag + the MP3's audio], dropping any ID3v2 tag the input already had. */
    public static byte[] retag(byte[] mp3, Tags tags) {
        int start = existingTagLength(mp3);
        byte[] tag = buildTag(tags);
        byte[] out = new byte[tag.length + (mp3.length - start)];
        System.arraycopy(tag, 0, out, 0, tag.length);
        System.arraycopy(mp3, start, out, tag.length, mp3.length - start);
        return out;
    }

    /** Length in bytes of an ID3v2 tag at the very start of [d] (header + body + footer), or 0. */
    public static int existingTagLength(byte[] d) {
        if (d == null || d.length < 10) return 0;
        if (d[0] != 0x49 || d[1] != 0x44 || d[2] != 0x33) return 0; // "ID3"
        int size = ((d[6] & 0x7F) << 21) | ((d[7] & 0x7F) << 14) | ((d[8] & 0x7F) << 7) | (d[9] & 0x7F);
        int footer = (d[5] & 0x10) != 0 ? 10 : 0;
        long total = 10L + size + footer;
        return (int) Math.min(total, d.length);
    }

    public static byte[] buildTag(Tags t) {
        ByteArrayOutputStream frames = new ByteArrayOutputStream();

        textFrame(frames, "TIT2", t.title);
        textFrame(frames, "TPE1", t.artist);
        textFrame(frames, "TPE2", t.albumArtist);
        textFrame(frames, "TALB", t.album);
        textFrame(frames, "TCON", t.genre);
        lyricsFrame(frames, t.lyricsLanguage, t.lyrics);
        pictureFrame(frames, t.coverJpeg);

        byte[] body = frames.toByteArray();
        ByteArrayOutputStream out = new ByteArrayOutputStream(body.length + 10);
        out.write('I');
        out.write('D');
        out.write('3');
        out.write(3); // version 2.3
        out.write(0); // revision
        out.write(0); // flags: no unsynchronisation, no extended header
        byte[] size = syncSafe(body.length);
        out.write(size, 0, 4);
        out.write(body, 0, body.length);
        return out.toByteArray();
    }

    // ---- frames -----------------------------------------------------------

    private static void textFrame(ByteArrayOutputStream out, String id, String text) {
        if (text == null || text.trim().isEmpty()) return;
        ByteArrayOutputStream p = new ByteArrayOutputStream();
        p.write(1); // encoding: UTF-16 with BOM
        byte[] s = utf16(text.trim());
        p.write(s, 0, s.length);
        frame(out, id, p.toByteArray());
    }

    private static void lyricsFrame(ByteArrayOutputStream out, String language, String lyrics) {
        if (lyrics == null) return;
        String text = lyrics.replace("\r\n", "\n").replace('\r', '\n').trim();
        if (text.isEmpty()) return;

        ByteArrayOutputStream p = new ByteArrayOutputStream();
        p.write(1); // UTF-16 with BOM
        byte[] lang = languageBytes(language);
        p.write(lang, 0, 3);
        p.write(0xFF); // content descriptor: empty string = BOM + terminator
        p.write(0xFE);
        p.write(0);
        p.write(0);
        byte[] s = utf16(text);
        p.write(s, 0, s.length);
        frame(out, "USLT", p.toByteArray());
    }

    private static void pictureFrame(ByteArrayOutputStream out, byte[] jpeg) {
        if (jpeg == null || jpeg.length == 0) return;
        ByteArrayOutputStream p = new ByteArrayOutputStream();
        p.write(0); // encoding for mime type + description: ISO-8859-1
        byte[] mime = "image/jpeg".getBytes(StandardCharsets.ISO_8859_1);
        p.write(mime, 0, mime.length);
        p.write(0);   // end of mime type
        p.write(3);   // picture type: front cover
        p.write(0);   // empty description
        p.write(jpeg, 0, jpeg.length);
        frame(out, "APIC", p.toByteArray());
    }

    private static void frame(ByteArrayOutputStream out, String id, byte[] payload) {
        byte[] idBytes = id.getBytes(StandardCharsets.ISO_8859_1);
        out.write(idBytes, 0, 4);
        int n = payload.length;
        out.write((n >>> 24) & 0xFF); // ID3v2.3 frame sizes are plain big-endian (not syncsafe)
        out.write((n >>> 16) & 0xFF);
        out.write((n >>> 8) & 0xFF);
        out.write(n & 0xFF);
        out.write(0); // frame flags
        out.write(0);
        out.write(payload, 0, payload.length);
    }

    // ---- helpers ------------------------------------------------------------

    private static byte[] utf16(String s) {
        Charset le = StandardCharsets.UTF_16LE;
        byte[] body = s.getBytes(le);
        byte[] out = new byte[body.length + 2];
        out[0] = (byte) 0xFF; // BOM, little endian
        out[1] = (byte) 0xFE;
        System.arraycopy(body, 0, out, 2, body.length);
        return out;
    }

    private static byte[] languageBytes(String language) {
        String lang = language == null ? "eng" : language.trim().toLowerCase(java.util.Locale.ROOT);
        if (lang.length() != 3) lang = "eng";
        for (int i = 0; i < 3; i++) {
            char c = lang.charAt(i);
            if (c < 'a' || c > 'z') return "eng".getBytes(StandardCharsets.ISO_8859_1);
        }
        return lang.getBytes(StandardCharsets.ISO_8859_1);
    }

    private static byte[] syncSafe(int n) {
        return new byte[] {
            (byte) ((n >>> 21) & 0x7F),
            (byte) ((n >>> 14) & 0x7F),
            (byte) ((n >>> 7) & 0x7F),
            (byte) (n & 0x7F)
        };
    }
}
