package com.limelight;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Single optional EasyTier endpoint. Keep in sync with DirectNetwork.Endpoint. */
final class OrbitEndpoint {
    private static final Pattern URL = Pattern.compile("(tcp|udp)://([a-z0-9.-]{1,253}):([1-9][0-9]{0,4})");
    private static final Pattern LABEL = Pattern.compile("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?");
    static String parse(String raw) {
        if (raw == null || raw.isEmpty()) return raw;
        String value = raw.toLowerCase(Locale.ROOT);
        Matcher m = URL.matcher(value);
        if (!m.matches() || Integer.parseInt(m.group(3)) > 65535 ||
                value.equals("tcp://dreamlife.indevs.in:11010") || value.equals("tcp://us01.225284.xyz:11010")) return null;
        String[] parts = m.group(2).split("\\.", -1);
        if (parts.length < 2 || parts[parts.length-1].equals("localhost")) return null;
        for (String part : parts) if (!LABEL.matcher(part).matches()) return null;
        if (parts[parts.length-1].matches(".*[a-z].*")) return value;
        if (parts.length != 4) return null;
        for (String part : parts) {
            if (!part.matches("0|[1-9][0-9]{0,2}") || Integer.parseInt(part) > 255) return null;
        }
        int first = Integer.parseInt(parts[0]);
        return first == 0 || first == 127 || first >= 224 || (first == 169 && parts[1].equals("254")) ? null : value;
    }
}
