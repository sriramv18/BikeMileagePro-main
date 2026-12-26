package com.sriram.bikemileagepro;


/** Local east/south coordinates in metres. A discontinuity consumes no replay distance. */
final class ReplayTrack {
    final double[] x, y, distance;
    final boolean[] connected;
    final int count;
    final double total, width, height;

    ReplayTrack(double[] lat, double[] lon) {
        int n = lat.length;
        x = new double[n];
        y = new double[n];
        distance = new double[n];
        connected = new boolean[n];
        boolean link = false;
        int k = 0;
        double north = 0, west = 0, minX = 0, maxX = 0, minY = 0, maxY = 0;
        for (int i = 0; i < n; i++) {
            if (!(Math.abs(lat[i]) <= 90 && Math.abs(lon[i]) <= 180)) {
                link = false;
                continue;
            }
            if (k == 0) { north = lat[i]; west = lon[i]; }
            x[k] = 111320 * Math.IEEEremainder(lon[i] - west, 360) * Math.cos(Math.toRadians(north));
            y[k] = 111320 * (north - lat[i]);
            minX = Math.min(minX, x[k]); maxX = Math.max(maxX, x[k]);
            minY = Math.min(minY, y[k]); maxY = Math.max(maxY, y[k]);
            connected[k] = link;
            if (k > 0) distance[k] = distance[k-1] + (link ? Math.hypot(x[k]-x[k-1], y[k]-y[k-1]) : 0);
            link = true;
            k++;
        }
        count = k;
        width = Math.max(1, maxX-minX);
        height = Math.max(1, maxY-minY);
        total = k == 0 ? 0 : distance[k-1];
        for (int i = 0; i < k; i++) {
            x[i] -= (maxX+minX)/2;
            y[i] -= (maxY+minY)/2;
        }
    }

    // First point beyond the playhead. Skip duplicate positions and gap boundaries.
    int next(double metres) {
        int lo = 0, hi = count;
        while (lo < hi) {
            int mid = (lo+hi) >>> 1;
            if (distance[mid] <= metres) lo = mid+1; else hi = mid;
        }
        return lo;
    }
}
