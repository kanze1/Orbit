package com.limelight;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The restricted Apollo OTP URL emitted by Orbit for Windows. No DNS or intent resolution. */
final class OrbitInvite {
    private static final Pattern OCTET = Pattern.compile("0|[1-9][0-9]{0,2}");
    private static final Pattern LINK = Pattern.compile(
            "art://([0-9.]{7,15}):([1-9][0-9]{0,4})\\?pin=([0-9]{4})" +
            "&passphrase=([A-Za-z0-9_-]{16,128})(?:&name=(?:[A-Za-z0-9._~+-]|%[0-9A-Fa-f]{2})*)?" +
            "(?:&direct=([A-F0-9]{64}))?");

    final String address;
    final int port;
    final String pin;
    final String passphrase;
    final String direct;

    private OrbitInvite(Matcher match) {
        address = match.group(1);
        port = Integer.parseInt(match.group(2));
        pin = match.group(3);
        passphrase = match.group(4);
        direct = match.group(5);
    }

    static OrbitInvite parse(String raw) {
        if (raw == null || raw.length() > 512) return null;
        Matcher match = LINK.matcher(raw);
        if (!match.matches()) return null;
        OrbitInvite invite = new OrbitInvite(match);
        if (invite.port > 65535 || privateV4(invite.address) == null) return null;
        if (invite.direct != null && !invite.address.equals("10.126.126.1")) return null;
        return invite;
    }

    static byte[] privateV4(String address) {
        if (address == null || address.length() > 15) return null;
        String[] parts = address.split("\\.", -1);
        if (parts.length != 4) return null;
        byte[] bytes = new byte[4];
        for (int i = 0; i < parts.length; i++) {
            if (!OCTET.matcher(parts[i]).matches()) return null;
            int value = Integer.parseInt(parts[i]);
            if (value > 255) return null;
            bytes[i] = (byte)value;
        }
        int first = bytes[0] & 255, second = bytes[1] & 255;
        boolean privateRange = first == 10 || (first == 172 && second >= 16 && second <= 31)
                || (first == 192 && second == 168);
        return privateRange ? bytes : null;
    }
}
