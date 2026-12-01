package com.musicconverter.app.core;

import java.util.regex.Pattern;

/** Builds safe "Artist - Title.mp3" file names. */
public final class FileNames {

    private FileNames() {}

    private static final Pattern ILLEGAL = Pattern.compile("[<>:\"/\\\\|?*\\u0000-\\u001F]");

    private static String clean(String text) {
        if (text == null) return "";
        String t = ILLEGAL.matcher(text).replaceAll("").trim();
        while (t.endsWith(".")) t = t.substring(0, t.length() - 1).trim();
        return t;
    }

    public static String fileName(String title, String artist) {
        String t = clean(title);
        String a = "unknown".equalsIgnoreCase(artist == null ? "" : artist.trim()) ? "" : clean(artist);

        String name;
        if (!a.isEmpty() && !t.isEmpty()) name = a + " - " + t;
        else if (!t.isEmpty()) name = t;
        else name = a;

        if (name.length() > 120) name = name.substring(0, 120).trim();
        if (name.isEmpty()) name = "song";
        return name + ".mp3";
    }
}
