package jp.jb23.torqueplugin;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Recover a v10 tank's distance from the private fuel journal, never from a button-time trip. */
final class TankJournal {
    private TankJournal() {}

    // Only the first nine columns are needed. Details can contain commas or doubled quotes.
    private static final Pattern EVENT = Pattern.compile(
            "^[^,]+,\"(STOP_BOUNDARY|CALIBRATION_BASELINE|FULL_TANK)\",\"(?:[^\"]|\"\")*+\","
            + "\"COMMIT_OK\",\"([^\"]+)\",\"([^\"]+)\",\"([^\"]+)\",\"[^\"]*\",\"([^\"]+)\".*");

    static double findTankStart(File directory, double tankOpen, double odo) throws IOException {
        if (!FuelMetrics.valid(tankOpen) || !FuelMetrics.valid(odo)) return Double.NaN;
        File[] days = directory.listFiles((dir, name) -> name.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}\\.csv"));
        if (days == null) return Double.NaN;
        Arrays.sort(days, Collections.reverseOrder());
        double fillTrip = Double.NaN;
        for (File day : days) {
            // Reverse journal order rather than sorting wall-clock timestamps.
            ArrayList<String> events = new ArrayList<>();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                    new FileInputStream(day), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (EVENT.matcher(line).matches()) events.add(line);
                }
            }
            for (int i = events.size() - 1; i >= 0; --i) {
                Matcher m = EVENT.matcher(events.get(i));
                if (!m.matches()) continue;
                boolean stop = "STOP_BOUNDARY".equals(m.group(1));
                if (stop && Double.isNaN(fillTrip)) continue;
                try {
                    double open = Double.parseDouble(m.group(2));
                    double boundary = Double.parseDouble(m.group(3));
                    double trip = Double.parseDouble(m.group(4));
                    if (boundary != tankOpen || !(open >= boundary)
                            || !FuelMetrics.valid(trip) || trip > odo) return Double.NaN;
                    if (stop) return open == boundary && trip <= fillTrip ? trip : Double.NaN;
                    if (!Double.isNaN(fillTrip) || Double.parseDouble(m.group(5)) != tankOpen)
                        return Double.NaN;
                    fillTrip = trip;
                } catch (NumberFormatException corrupt) {
                    return Double.NaN;
                }
            }
        }
        return Double.NaN;
    }
}
