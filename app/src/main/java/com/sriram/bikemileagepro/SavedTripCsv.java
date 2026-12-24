package com.sriram.bikemileagepro;

import java.io.IOException;
import java.io.Writer;
import java.util.StringTokenizer;

/** Export stored observations only. Time between plotted points includes stationary time. */
final class SavedTripCsv {
    static void write(Writer out, String route, double km, int minutes, long totalMs,
                      long unknownMs, int stops, String quality) throws IOException {
        out.write("record,point,segment,fix_epoch_ms,accuracy_m,since_previous_point_ms,distance_km,duration_minutes,total_ms,unknown_ms,stop_count,quality\n");
        out.write("saved_summary,,,,,," + km + "," + minutes + "," +
                (totalMs > 0 ? totalMs + "," + unknownMs : ",") + "," + stops + "," +
                (quality.matches("[A-Za-z_]+") ? quality : "UNKNOWN") + "\n");
        StringTokenizer entries = new StringTokenizer(route, ";");
        int point = 0, segment = 0;
        Long previous = null;
        while (entries.hasMoreTokens()) {
            String[] f = entries.nextToken().split(",", -1);
            if (f.length >= 2 && f[0].equals("NaN") && f[1].equals("NaN")) {
                segment++;
                String kind = f.length > 2 && (f[2].equals("coverage") || f[2].equals("resume"))
                        ? f[2] : "segment";
                out.write(kind + "_break,," + segment + ",,,,,,,,,\n");
                continue;
            }
            if (f.length < 2 || !coordinate(f[0], 90) || !coordinate(f[1], 180)) {
                out.write("unreadable_point,,,,,,,,,,,\n");
                previous = null;
                continue;
            }
            Long time = null;
            if (f.length >= 4) {
                try {
                    long value = Long.parseLong(f[3]);
                    if (value > 0) time = value;
                } catch (NumberFormatException ignored) { }
            }
            String accuracy = "";
            if (f.length >= 5) {
                try {
                    double value = Double.parseDouble(f[4]);
                    if (Double.isFinite(value) && value >= 0) accuracy = Double.toString(value);
                } catch (NumberFormatException ignored) { }
            }
            String delta = previous != null && time != null && time >= previous
                    ? Long.toString(time - previous) : "";
            out.write("saved_point," + (++point) + "," + segment + "," +
                    (time == null ? "" : time.toString()) + "," + accuracy + "," + delta + ",,,,,,\n");
            previous = time;
        }
    }

    private static boolean coordinate(String raw, int limit) {
        try { return Math.abs(Double.parseDouble(raw)) <= limit; }
        catch (NumberFormatException ignored) { return false; }
    }
}
