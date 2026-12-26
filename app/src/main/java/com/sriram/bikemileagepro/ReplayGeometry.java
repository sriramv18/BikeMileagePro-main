package com.sriram.bikemileagepro;

/** Matches ReplayTrack's valid-point indices. Coordinates in GeoJSON are longitude first. */
final class ReplayGeometry {
    final ReplayTrack track;
    final double[] lat, lon;

    ReplayGeometry(double[] latitude, double[] longitude) {
        track = new ReplayTrack(latitude, longitude);
        lat = new double[track.count];
        lon = new double[track.count];
        int n = 0;
        for (int i = 0; i < latitude.length; i++) {
            if (Math.abs(latitude[i]) <= 90 && Math.abs(longitude[i]) <= 180) {
                lat[n] = latitude[i];
                lon[n++] = longitude[i];
            }
        }
    }

    // Compass heading over a short distance window, never across a route break.
    double heading(double fraction) {
        if (track.count < 2 || track.total <= 0) return 0;
        double m = Math.max(0, Math.min(1, fraction)) * track.total;
        int a = Math.max(0, track.next(m) - 1), b = a;
        while (a > 0 && track.connected[a] && track.distance[a] > m - 5) a--;
        while (b + 1 < track.count && track.connected[b+1] && track.distance[b] < m + 5) b++;
        double east = track.x[b] - track.x[a], north = track.y[a] - track.y[b];
        if (east == 0 && north == 0) return 0;
        return (Math.toDegrees(Math.atan2(east, north)) + 360) % 360;
    }

    double[] position(double fraction) {
        if (track.count == 0) return null;
        if (fraction <= 0) return new double[]{lat[0], lon[0]};
        double m = fraction * track.total;
        int k = track.next(m), j = k-1;
        if (k == track.count) return new double[]{lat[j], lon[j]};
        double t = (m-track.distance[j])/(track.distance[k]-track.distance[j]);
        double x = lon[j] + Math.IEEEremainder(lon[k]-lon[j], 360)*t;
        return new double[]{lat[j]+(lat[k]-lat[j])*t, Math.IEEEremainder(x, 360)};
    }

    // Keep the complete static route. Bound the size of the moving highlight.
    String lines(double fraction, boolean highlight) {
        int end = track.next(track.total * fraction);
        int step = highlight ? Math.max(1, track.count / 500) : 1;
        StringBuilder out = new StringBuilder("{\"type\":\"MultiLineString\",\"coordinates\":[");
        boolean first = true;
        for (int start = 0; start < end;) {
            int limit = start+1;
            while (limit < end && track.connected[limit]) limit++;
            boolean extend = limit == end && end < track.count && track.connected[end];
            if (limit-start > 1 || extend) {
                if (!first) out.append(',');
                first = false;
                out.append('[');
                for (int i = start; i < limit; i++) {
                    if (i != limit-1 && (i-start)%step != 0) continue;
                    if (i > start) out.append(',');
                    out.append('[').append(lon[i]).append(',').append(lat[i]).append(']');
                }
                if (extend) {
                    double[] p = position(fraction);
                    out.append(",[").append(p[1]).append(',').append(p[0]).append(']');
                }
                out.append(']');
            }
            start = limit;
        }
        return out.append("]}").toString();
    }
}
