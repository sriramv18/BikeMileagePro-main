package com.sriram.bikemileagepro;

import java.io.*;
import java.nio.file.Files;
import java.util.UUID;
import org.junit.Test;

public class TripCsvTest {
    @Test public void isolatesTripsAcrossRestartAndDeletion() throws IOException {
        File root = Files.createTempDirectory("ride-log").toFile();
        String id = UUID.randomUUID().toString();
        TripCsv a = new TripCsv(root, id);
        TripCsv b = new TripCsv(root, UUID.randomUUID().toString());
        try {
            if (a.available()) throw new AssertionError();
            row(a, "armed");
            row(b, "provider_off");
            row(new TripCsv(root, id), "trip_saved");
            try (BufferedReader in = new BufferedReader(new InputStreamReader(a.open()))) {
                String header = in.readLine();
                if (header.split(",").length != 17 || header.contains("latitude")) throw new AssertionError();
                for (String event : new String[]{"armed", "trip_saved"}) {
                    String[] fields = in.readLine().split(",", -1);
                    if (fields.length != 17 || !event.equals(fields[2])) throw new AssertionError();
                }
                if (in.readLine() != null) throw new AssertionError();
            }
            a.delete();
            if (a.available() || !b.available()) throw new AssertionError();
        } finally {
            a.delete();
            b.delete();
            Files.delete(root.toPath());
        }
    }

    private void row(TripCsv file, String event) throws IOException {
        file.append(1L, 2L, event, null, null, null, null, null, null, null,
                4, false, true, true, true, 9.64, 30000L);
    }
}
