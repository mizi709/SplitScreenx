package com.splitscreenx.auto;

/** Coordinates are stored and rendered only as canonical finite decimal numbers. */
public final class MapCenter {
    private MapCenter() {}
    public static String parse(String text) {
        if (text == null || text.length() > 80) return null;
        String[] parts = text.split(",", -1);
        if (parts.length != 2) return null;
        try {
            double lat = Double.parseDouble(parts[0].trim());
            double lon = Double.parseDouble(parts[1].trim());
            if (!(Math.abs(lat) <= 90 && Math.abs(lon) <= 180)) return null;
            return String.format(java.util.Locale.ROOT, "%.6f,%.6f", lat, lon);
        } catch (NumberFormatException e) { return null; }
    }
}
