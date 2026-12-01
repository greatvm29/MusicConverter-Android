package com.musicconverter.app.core;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Text cleaning and fuzzy matching used to find the right track in online catalogs.
 * Pure Java, no Android APIs.
 */
public final class TextMatch {

    private TextMatch() {}

    private static final int FLAGS = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;

    private static final Pattern BRACKET_NOISE = Pattern.compile(
            "\\s*[\\(\\[\\{][^\\)\\]\\}]*\\b(official|video|audio|lyrics?|lyrical|visuali[sz]er|hd|hq|4k|"
                    + "remaster(ed)?|music|mv|live|explicit|clip|clean)\\b[^\\)\\]\\}]*[\\)\\]\\}]", FLAGS);
    private static final Pattern DASH_NOISE = Pattern.compile(
            "\\s*[-\\u2013\\u2014]\\s*(official|lyrics?|audio|video|music video)\\b.*$", FLAGS);
    private static final Pattern SPACES = Pattern.compile("\\s+");
    private static final Pattern FEAT = Pattern.compile("\\b(feat|ft|featuring)\\b.*", FLAGS);
    private static final Pattern VEVO = Pattern.compile("\\s*vevo$", FLAGS);
    private static final Pattern OFFICIAL_SUFFIX = Pattern.compile("\\s+official$", FLAGS);
    private static final Pattern YEAR = Pattern.compile("^(19|20)\\d\\d$");

    /** Words that make a track a different version of the song (never a match unless we asked for it). */
    private static final String[] VERSION_WORDS = {
        "live", "karaoke", "instrumental", "remix", "acoustic", "cover", "tribute", "demo", "unplugged"
    };
    /** Harmless edition words, ignored when comparing titles. */
    private static final String[] EDITION_WORDS = {
        "remastered", "remaster", "deluxe", "edition", "explicit", "single", "mono", "stereo", "bonus"
    };

    // ---- title / channel cleaning --------------------------------------------

    /** "Artist - Song (Official Video) | Label" -> "Artist - Song" */
    public static String cleanTitle(String raw) {
        if (raw == null) return "";
        String text = BRACKET_NOISE.matcher(raw).replaceAll("");
        text = DASH_NOISE.matcher(text).replaceAll("");
        int bar = text.indexOf('|');
        if (bar >= 0) text = text.substring(0, bar);
        int wideBar = text.indexOf('\uFF5C');
        if (wideBar >= 0) text = text.substring(0, wideBar);
        text = SPACES.matcher(text).replaceAll(" ").trim();
        return text.isEmpty() ? raw.trim() : text;
    }

    /** "Coldplay - Topic" / "ColdplayVEVO" -> "Coldplay". Returns "" when nothing usable. */
    public static String cleanChannel(String channel) {
        if (channel == null) return "";
        String c = channel.trim();
        if (c.endsWith(" - Topic")) c = c.substring(0, c.length() - " - Topic".length());
        c = VEVO.matcher(c).replaceAll("");
        c = OFFICIAL_SUFFIX.matcher(c).replaceAll("");
        return c.trim();
    }

    /**
     * Best guess of {artist, title} from a YouTube video title and channel name.
     * "Artist - Title" titles are split; otherwise the channel is the artist.
     * The artist is "" when unknown.
     */
    public static String[] guessArtistTitle(String rawTitle, String channel) {
        String cleaned = cleanTitle(rawTitle);
        String[] delimiters = {" - ", " \u2013 ", " \u2014 "};
        int best = -1;
        int bestLen = 0;
        for (String d : delimiters) {
            int idx = cleaned.indexOf(d);
            if (idx >= 0 && (best < 0 || idx < best)) {
                best = idx;
                bestLen = d.length();
            }
        }
        if (best > 0) {
            String left = cleaned.substring(0, best).trim();
            String right = cleaned.substring(best + bestLen).trim();
            if (!left.isEmpty() && !right.isEmpty()) return new String[] {left, right};
        }
        return new String[] {cleanChannel(channel), cleaned};
    }

    /** Removes "feat. ..." from a name used in a search query. */
    public static String withoutFeat(String s) {
        if (s == null) return "";
        return FEAT.matcher(s).replaceAll("").trim();
    }

    // ---- normalisation + similarity ---------------------------------------------

    /** Lowercase, drop "feat. ...", punctuation -> spaces. Keeps letters of every script. */
    public static String norm(String s) {
        if (s == null) return "";
        String lower = FEAT.matcher(s.toLowerCase(Locale.ROOT)).replaceAll("");
        StringBuilder sb = new StringBuilder(lower.length());
        for (int i = 0; i < lower.length(); i++) {
            char ch = lower.charAt(i);
            sb.append(Character.isLetterOrDigit(ch) ? ch : ' ');
        }
        return SPACES.matcher(sb.toString()).replaceAll(" ").trim();
    }

    /** norm() without edition words and years ("Yellow Remastered 2011" -> "yellow"). */
    private static String normTitle(String s) {
        String n = norm(s);
        if (n.isEmpty()) return n;
        StringBuilder sb = new StringBuilder();
        for (String token : n.split(" ")) {
            if (token.isEmpty()) continue;
            if (YEAR.matcher(token).matches() || contains(EDITION_WORDS, token)) continue;
            if (sb.length() > 0) sb.append(' ');
            sb.append(token);
        }
        return sb.toString();
    }

    private static boolean contains(String[] words, String token) {
        for (String w : words) if (w.equals(token)) return true;
        return false;
    }

    private static boolean hasVersionWord(String normalized) {
        for (String token : normalized.split(" ")) {
            if (contains(VERSION_WORDS, token)) return true;
        }
        return false;
    }

    /** Similarity 0..1 of two already-normalised strings. */
    public static double sim(String a, String b) {
        if (a.isEmpty() || b.isEmpty()) return 0.0;
        if (a.equals(b)) return 1.0;

        double best = levenshteinRatio(a, b);

        Set<String> ta = tokens(a);
        Set<String> tb = tokens(b);
        Set<String> union = new HashSet<String>(ta);
        union.addAll(tb);
        Set<String> inter = new HashSet<String>(ta);
        inter.retainAll(tb);
        if (!union.isEmpty()) best = Math.max(best, inter.size() / (double) union.size());

        Set<String> small = ta.size() <= tb.size() ? ta : tb;
        Set<String> large = ta.size() <= tb.size() ? tb : ta;
        if (!small.isEmpty() && large.containsAll(small)) {
            best = Math.max(best, 0.7 + 0.25 * small.size() / (double) large.size());
        }
        return best;
    }

    private static Set<String> tokens(String s) {
        Set<String> out = new HashSet<String>();
        for (String t : s.split(" ")) if (!t.isEmpty()) out.add(t);
        return out;
    }

    private static double levenshteinRatio(String a, String b) {
        int n = a.length();
        int m = b.length();
        int[] prev = new int[m + 1];
        int[] cur = new int[m + 1];
        for (int j = 0; j <= m; j++) prev[j] = j;
        for (int i = 1; i <= n; i++) {
            cur[0] = i;
            for (int j = 1; j <= m; j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(prev[j] + 1, cur[j - 1] + 1), prev[j - 1] + cost);
            }
            int[] swap = prev;
            prev = cur;
            cur = swap;
        }
        return 1.0 - prev[m] / (double) Math.max(n, m);
    }

    // ---- scoring a catalog result against what we know ------------------------------

    public static final class Score {
        public double titleSim;
        public double artistSim;
        public double score;
        /** Seconds difference between lengths, or Integer.MAX_VALUE when unknown. */
        public int durationDiff = Integer.MAX_VALUE;
        public boolean accepted;
    }

    /**
     * Compares what we know about a song (title, artist, length) with a catalog result.
     * A result is accepted only when the title AND the artist agree (or the title is an exact
     * match with an almost identical length). Live/karaoke/remix/etc. versions are rejected
     * unless the song we are looking for is one too.
     */
    public static Score evaluate(String guessTitle, String guessArtist, int guessSeconds,
                                 String candTitle, String candArtist, int candSeconds) {
        String gTitle = normTitle(guessTitle);
        String gArtist = "unknown".equalsIgnoreCase(guessArtist == null ? "" : guessArtist.trim())
                ? "" : norm(guessArtist);
        String cTitle = normTitle(candTitle);
        String cArtist = norm(candArtist);

        // YouTube titles are sometimes "Title - Artist": also try the swapped reading.
        double directTitle = sim(gTitle, cTitle);
        double directArtist = sim(gArtist, cArtist);
        double swapTitle = sim(gArtist, cTitle);
        double swapArtist = sim(gTitle, cArtist);
        boolean swapped = (0.6 * swapTitle + 0.4 * swapArtist) > (0.6 * directTitle + 0.4 * directArtist);

        Score s = new Score();
        s.titleSim = swapped ? swapTitle : directTitle;
        s.artistSim = swapped ? swapArtist : directArtist;

        // A different version of the song (live, karaoke ...) is not a match.
        if (hasVersionWord(cTitle) && !hasVersionWord(gTitle) && !(swapped && hasVersionWord(gArtist))) {
            s.titleSim = Math.min(s.titleSim, 0.5);
        }

        if (guessSeconds > 0 && candSeconds > 0) {
            s.durationDiff = Math.abs(guessSeconds - candSeconds);
        }

        s.score = 0.6 * s.titleSim + 0.4 * s.artistSim;
        if (s.durationDiff <= 3) s.score += 0.1;
        else if (s.durationDiff <= 10) s.score += 0.05;

        s.accepted = s.titleSim >= 0.8
                && (s.artistSim >= 0.6 || (s.durationDiff <= 3 && s.titleSim >= 0.95));
        return s;
    }
}
