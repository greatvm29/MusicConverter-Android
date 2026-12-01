package com.musicconverter.app.core;

/** Reads the real playing length of an MP3 (MPEG audio layer III) from its frame headers. */
public final class Mp3Info {

    private Mp3Info() {}

    private static final int[] BITRATE_V1_L3 = {0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320};
    private static final int[] BITRATE_V2_L3 = {0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160};
    private static final int[] RATE_V1 = {44100, 48000, 32000};
    private static final int[] RATE_V2 = {22050, 24000, 16000};
    private static final int[] RATE_V25 = {11025, 12000, 8000};

    /**
     * Duration in seconds, or 0 if it cannot be determined. Uses the Xing/Info frame count
     * written by LAME when present, otherwise estimates from the (constant) bitrate.
     */
    public static double durationSeconds(byte[] d) {
        if (d == null) return 0;
        int start = Id3Writer.existingTagLength(d);
        int limit = Math.min(d.length - 4, start + 256 * 1024);

        for (int i = start; i < limit; i++) {
            if ((d[i] & 0xFF) != 0xFF || (d[i + 1] & 0xE0) != 0xE0) continue;

            int versionBits = (d[i + 1] >> 3) & 3;      // 3 = MPEG1, 2 = MPEG2, 0 = MPEG2.5
            int layerBits = (d[i + 1] >> 1) & 3;        // 1 = layer III
            boolean hasCrc = (d[i + 1] & 1) == 0;
            int bitrateIdx = (d[i + 2] >> 4) & 0xF;
            int rateIdx = (d[i + 2] >> 2) & 3;
            int padding = (d[i + 2] >> 1) & 1;
            boolean mono = ((d[i + 3] >> 6) & 3) == 3;

            if (versionBits == 1 || layerBits != 1) continue;
            if (bitrateIdx == 0 || bitrateIdx == 15 || rateIdx == 3) continue;

            boolean mpeg1 = versionBits == 3;
            int bitrate = (mpeg1 ? BITRATE_V1_L3 : BITRATE_V2_L3)[bitrateIdx] * 1000;
            int sampleRate = (versionBits == 3 ? RATE_V1 : (versionBits == 2 ? RATE_V2 : RATE_V25))[rateIdx];
            int samplesPerFrame = mpeg1 ? 1152 : 576;
            int frameLength = (mpeg1 ? 144 : 72) * bitrate / sampleRate + padding;
            if (frameLength < 24) continue;

            // Make sure this is a real frame: another frame header must follow it.
            int next = i + frameLength;
            if (next + 1 < d.length && ((d[next] & 0xFF) != 0xFF || (d[next + 1] & 0xE0) != 0xE0)) continue;

            // Xing / Info header (LAME writes "Info" for constant bitrate, "Xing" for VBR).
            int sideInfo = mpeg1 ? (mono ? 17 : 32) : (mono ? 9 : 17);
            int tag = i + 4 + (hasCrc ? 2 : 0) + sideInfo;
            if (tag + 12 <= d.length && isXing(d, tag)) {
                int flags = readInt(d, tag + 4);
                if ((flags & 1) != 0) {
                    long frames = readInt(d, tag + 8) & 0xFFFFFFFFL;
                    if (frames > 0) return frames * (double) samplesPerFrame / sampleRate;
                }
            }

            // No frame count: estimate from the bitrate (accurate for constant bitrate files).
            long audioBytes = d.length - i;
            if (audioBytes >= 128 && d[d.length - 128] == 'T' && d[d.length - 127] == 'A' && d[d.length - 126] == 'G') {
                audioBytes -= 128; // ID3v1 footer
            }
            return audioBytes * 8.0 / bitrate;
        }
        return 0;
    }

    private static boolean isXing(byte[] d, int p) {
        return (d[p] == 'X' && d[p + 1] == 'i' && d[p + 2] == 'n' && d[p + 3] == 'g')
                || (d[p] == 'I' && d[p + 1] == 'n' && d[p + 2] == 'f' && d[p + 3] == 'o');
    }

    private static int readInt(byte[] d, int p) {
        return ((d[p] & 0xFF) << 24) | ((d[p + 1] & 0xFF) << 16) | ((d[p + 2] & 0xFF) << 8) | (d[p + 3] & 0xFF);
    }
}
