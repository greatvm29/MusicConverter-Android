package com.musicconverter.app.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Parses and formats LRC ("[mm:ss.xx]line") synchronized lyrics. Pure Java, no Android APIs. */
public final class Lrc {

    private Lrc() {}

    public static final class Line {
        public final long timeMs;
        public final String text;

        public Line(long timeMs, String text) {
            this.timeMs = timeMs;
            this.text = text;
        }
    }

    private static final Pattern TIME = Pattern.compile("\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?\\]");
    private static final Pattern OFFSET =
            Pattern.compile("^\\s*\\[offset:\\s*([+-]?\\d+)\\s*\\]", Pattern.CASE_INSENSITIVE);
    private static final Pattern WORD_TAG = Pattern.compile("<\\d{1,3}:\\d{1,2}(?:[.:]\\d{1,3})?>");

    /** Parses LRC text into time-sorted lines. Header tags ([ar:], [ti:] ...) are ignored. */
    public static List<Line> parse(String lrc) {
        List<Line> lines = new ArrayList<Line>();
        if (lrc == null) return lines;

        long offsetMs = 0;
        String[] rows = lrc.replace("\r\n", "\n").replace('\r', '\n').split("\n");

        for (String raw : rows) {
            String row = raw.trim();
            if (row.isEmpty()) continue;

            Matcher offset = OFFSET.matcher(row);
            if (offset.find()) {
                try {
                    offsetMs = Long.parseLong(offset.group(1));
                } catch (NumberFormatException ignored) {
                    offsetMs = 0;
                }
                continue;
            }

            List<Long> times = new ArrayList<Long>();
            int pos = 0;
            Matcher m = TIME.matcher(row);
            while (pos < row.length()) {
                m.region(pos, row.length());
                if (!m.lookingAt()) break;
                times.add(toMs(m.group(1), m.group(2), m.group(3)));
                pos = m.end();
            }
            if (times.isEmpty()) continue; // header tag or stray text

            String text = WORD_TAG.matcher(row.substring(pos)).replaceAll("").trim();
            for (Long t : times) {
                lines.add(new Line(t, text));
            }
        }

        // LRC offset: positive value makes lyrics appear sooner.
        if (offsetMs != 0) {
            List<Line> shifted = new ArrayList<Line>();
            for (Line l : lines) {
                shifted.add(new Line(Math.max(0, l.timeMs - offsetMs), l.text));
            }
            lines = shifted;
        }

        Collections.sort(lines, new Comparator<Line>() {
            @Override
            public int compare(Line a, Line b) {
                return a.timeMs < b.timeMs ? -1 : (a.timeMs > b.timeMs ? 1 : 0);
            }
        });
        return lines;
    }

    private static long toMs(String min, String sec, String frac) {
        long ms = Long.parseLong(min) * 60000L + Long.parseLong(sec) * 1000L;
        if (frac != null && !frac.isEmpty()) {
            long f = Long.parseLong(frac);
            if (frac.length() == 1) f *= 100;
            else if (frac.length() == 2) f *= 10;
            ms += f;
        }
        return ms;
    }

    /** True if the text parses into at least 3 timestamped lines. */
    public static boolean looksSynced(String text) {
        return parse(text).size() >= 3;
    }

    /** Clean LRC text: "[mm:ss.xx]line" per row, offset applied, headers removed. */
    public static String toLrcText(List<Line> lines) {
        StringBuilder sb = new StringBuilder();
        for (Line l : lines) {
            long cs = l.timeMs / 10;
            long minutes = cs / 6000;
            long seconds = (cs / 100) % 60;
            long hundredths = cs % 100;
            sb.append(String.format(Locale.ROOT, "[%02d:%02d.%02d]", minutes, seconds, hundredths));
            sb.append(l.text).append('\n');
        }
        return sb.toString().trim();
    }

    /** Plain text (no timestamps) from synced lines. */
    public static String toPlain(List<Line> lines) {
        StringBuilder sb = new StringBuilder();
        boolean lastBlank = true; // drops leading blank lines, collapses runs of blank lines
        for (Line l : lines) {
            boolean blank = l.text.isEmpty();
            if (blank && lastBlank) continue;
            sb.append(l.text).append('\n');
            lastBlank = blank;
        }
        return sb.toString().trim();
    }
}
