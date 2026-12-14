package com.aurora.client.memory;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.Locale;
import java.util.regex.Pattern;

/** Presentation for Aurora's generated filenames. User titles stay literal. */
public record MemoryTitle(String text, boolean generated) {
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("uuuu-MM-dd_HH.mm.ss", Locale.ROOT)
            .withResolverStyle(ResolverStyle.STRICT);
    private static final Pattern SUFFIX = Pattern.compile(
            "( recording(?: part [1-9][0-9]*)?| manual session| fight| vs [^ ]+)?(_[0-9]+)?( trimmed(_[0-9]+)?)?");

    public record Labels(MemoryTitle original, String maskedName, MemoryTitle maskedTitle) {}

    /** Generated titles are searchable by both their readable time and the visible filename. */
    public String searchName(String displayName) {
        return generated ? text + " " + displayName : text;
    }

    public static Labels labels(String name) {
        String masked = MemoryLibrary.displayName(name, true);
        MemoryTitle title = of(name);
        return new Labels(title, masked, masked.equals(name) ? title : of(masked));
    }

    public static MemoryTitle of(String name) {
        if (name.length() < 19 || name.charAt(10) != '_' || name.charAt(4) != '-' || name.charAt(7) != '-')
            return new MemoryTitle(name, false);
        var suffix = SUFFIX.matcher(name).region(19, name.length());
        if (!suffix.matches()) return new MemoryTitle(name, false);
        try {
            LocalDateTime.parse(name.substring(0, 19), STAMP);
        } catch (DateTimeParseException ignored) {
            return new MemoryTitle(name, false);
        }
        String kind = suffix.group(1);
        String label;
        if (kind == null) label = "Clip";
        else if (kind.startsWith(" vs ")) label = "Fight" + kind;
        else label = Character.toUpperCase(kind.charAt(1)) + kind.substring(2);
        if (suffix.group(3) != null) label = "Trimmed " + Character.toLowerCase(label.charAt(0)) + label.substring(1);
        boolean fightClip = " manual session".equals(kind) || " fight".equals(kind)
                || (kind != null && kind.startsWith(" vs "));
        String time = name.substring(11, 19).replace('.', ':');
        // The fight's start time and the moment its clip was saved can differ.
        String heading = label + (fightClip ? " · Saved " : " · ") + time;
        if (suffix.group(2) != null) heading += " · Copy " + suffix.group(2).substring(1);
        if (suffix.group(4) != null) heading += " · Copy " + suffix.group(4).substring(1);
        return new MemoryTitle(heading, true);
    }
}
