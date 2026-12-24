package com.sriram.bikemileagepro;

import java.io.StringWriter;
import org.junit.Test;

public class SavedTripCsvTest {
    @Test public void savedPointsAndLegacyTrips() throws Exception {
        for (String route : new String[]{"", "12.345,80.321;13,81",
                "12.345,80.321,0,1000,8;NaN,NaN,coverage;13,81,1,46000,5"}) {
            StringWriter out = new StringWriter();
            SavedTripCsv.write(out, route, 9.64, 46, 0, 0, 0, "LEGACY");
            String csv = out.toString();
            for (String row : csv.split("\n"))
                if (row.split(",", -1).length != 12) throw new AssertionError(row);
            if (csv.contains("12.345") || !csv.contains("saved_summary,,,,,,9.64,46,,,0,LEGACY"))
                throw new AssertionError(csv);
            if (route.isEmpty() && csv.contains("saved_point")) throw new AssertionError();
            if (route.contains("coverage")) {
                if (!csv.contains("coverage_break") || !csv.contains("saved_point,2,1,46000,5.0,45000,"))
                    throw new AssertionError(csv);
            } else if (csv.contains("break") || csv.contains("45000")) throw new AssertionError();
        }
    }
}
