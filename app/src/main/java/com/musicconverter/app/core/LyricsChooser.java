package com.musicconverter.app.core;

import java.util.List;

/**
 * Chooses which lyrics record (from LRCLIB) to embed, and whether its timestamps can be trusted.
 *
 * Timestamps only make sense if the MP3 is (almost) exactly as long as the track the lyrics were
 * timed for - a music video with an intro would show every line late. So synced lyrics are used
 * only when the lengths agree; otherwise the same lyrics are embedded as plain text.
 */
public final class LyricsChooser {

    private LyricsChooser() {}

    /** Max difference (seconds) between the MP3 length and the lyrics' track length for synced lyrics. */
    public static final double SYNC_TOLERANCE_SECONDS = 3.0;

    public static final class Record {
        public String track = "";
        public String artist = "";
        public String album = "";
        public double durationSeconds = 0;
        public String plain = "";
        public String synced = "";
        public boolean instrumental = false;
    }

    public static final class Choice {
        /** Text for the USLT frame: LRC text when [synced], otherwise plain lyrics. */
        public final String text;
        public final boolean synced;

        Choice(String text, boolean synced) {
            this.text = text;
            this.synced = synced;
        }
    }

    /**
     * @param audioSeconds real length of our MP3 in seconds (0 if unknown: then lyrics are never synced)
     * @return the lyrics to embed, or null if nothing suitable was found
     */
    public static Choice pick(String title, String artist, double audioSeconds, List<Record> records) {
        if (records == null) return null;
        boolean artistKnown = artist != null && !artist.trim().isEmpty()
                && !"unknown".equalsIgnoreCase(artist.trim());

        Record best = null;
        double bestRank = -1;

        for (Record r : records) {
            if (r == null || r.instrumental) continue;
            boolean hasSynced = r.synced != null && Lrc.looksSynced(r.synced);
            boolean hasPlain = r.plain != null && !r.plain.trim().isEmpty();
            if (!hasSynced && !hasPlain) continue;

            TextMatch.Score s = TextMatch.evaluate(title, artist, 0, r.track, r.artist, 0);
            if (s.titleSim < 0.8) continue;
            if (artistKnown && s.artistSim < 0.6) continue;

            double diff = audioSeconds > 0 && r.durationSeconds > 0
                    ? Math.abs(r.durationSeconds - audioSeconds) : 9999;
            boolean syncUsable = hasSynced && diff <= SYNC_TOLERANCE_SECONDS;

            // Prefer a record whose timestamps fit, then a closer match, then a closer length.
            double rank = (syncUsable ? 1000 : 0) + 10 * (s.titleSim + (artistKnown ? s.artistSim : 0))
                    - Math.min(diff, 100) / 100.0;
            if (rank > bestRank) {
                bestRank = rank;
                best = r;
            }
        }
        if (best == null) return null;

        double diff = audioSeconds > 0 && best.durationSeconds > 0
                ? Math.abs(best.durationSeconds - audioSeconds) : 9999;
        boolean hasSynced = best.synced != null && Lrc.looksSynced(best.synced);

        if (hasSynced && diff <= SYNC_TOLERANCE_SECONDS) {
            return new Choice(Lrc.toLrcText(Lrc.parse(best.synced)), true);
        }

        String plain = best.plain != null ? best.plain.trim() : "";
        if (plain.isEmpty() && hasSynced) plain = Lrc.toPlain(Lrc.parse(best.synced));
        if (plain.isEmpty()) return null;
        return new Choice(plain, false);
    }
}
