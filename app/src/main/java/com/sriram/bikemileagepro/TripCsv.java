package com.sriram.bikemileagepro;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** Called on the diagnostic writer queue. A new service can reopen the same trip. */
final class TripCsv {
    private final File file;
    private static final String HEADER = "received_ms,elapsed_ms,event,fix_ms,delivery_delay_ms,accuracy_m,speed_mps,accepted_delta_ms,step_m,net_m,satellites_used,screen_interactive,power_save,precise_permission,gps_enabled,distance_km,unknown_ms";

    TripCsv(File root, String uid) {
        file = new File(root, "ride-" + UUID.fromString(uid) + ".csv");
    }

    boolean available() { return file.length() > 0; }

    void append(Object... values) throws IOException {
        if (values.length != HEADER.split(",").length) throw new IllegalArgumentException();
        boolean first = !available();
        try (Writer out = new OutputStreamWriter(new FileOutputStream(file, true), StandardCharsets.UTF_8)) {
            if (first) out.write(HEADER + "\n");
            for (int i = 0; i < values.length; i++) {
                if (i > 0) out.write(',');
                if (values[i] != null) out.write(values[i].toString());
            }
            out.write('\n');
        }
    }

    void delete() throws IOException {
        if (file.exists() && !file.delete()) throw new IOException("GPS log deletion failed");
    }

    FileInputStream open() throws IOException { return new FileInputStream(file); }
}
