package jp.jb23.torqueplugin;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;

/** Host regression test, no Android SDK or live vehicle data needed.
 * javac -d /tmp/jm23-test app/src/main/java/jp/jb23/torqueplugin/{TankJournal,FuelMetrics}.java tests/FuelMetricsTest.java
 * java -cp /tmp/jm23-test jp.jb23.torqueplugin.FuelMetricsTest
 */
public final class FuelMetricsTest {
    static int checks;
    static void expect(double actual, double expected) {
        if (!(Double.isNaN(expected) ? Double.isNaN(actual) : Math.abs(actual - expected) < 1e-8))
            throw new AssertionError("expected " + expected + ", got " + actual);
        checks++;
    }

    public static void main(String[] args) throws Exception {
        double na = Double.NaN;
        FuelMetrics m = new FuelMetrics(123.75, 100, 60., 10., 0, null, null);
        expect(m.odoKm, 123.75);
        expect(m.tankKm, 23.75);
        expect(m.litersPerHour, na);
        expect(m.instantKmPerLiter, na);
        expect(m.averageKmPerLiter, na);
        expect(m.rangeKm, na);
        m = new FuelMetrics(150, 100, 60., 10., 0.5, 4., 36.);
        expect(m.litersPerHour, 5);
        expect(m.instantKmPerLiter, 12);
        expect(m.averageKmPerLiter, 12.5);
        expect(m.rangeKm, 450);
        m = new FuelMetrics(150, 100, 0., 2., 0.5, 5., 35.);
        expect(m.instantKmPerLiter, na);
        expect(m.litersPerHour, 1);
        expect(m.averageKmPerLiter, 10);
        expect(m.rangeKm, 350);
        m = new FuelMetrics(150, 100, 40., 0., 0.5, 40., 0.);
        expect(m.instantKmPerLiter, na);
        expect(m.litersPerHour, 0);
        expect(m.rangeKm, 0);
        m = new FuelMetrics(150, 150, 5., 10., 0.5, 0., 40.);
        expect(m.instantKmPerLiter, na);
        expect(m.averageKmPerLiter, na);
        expect(m.rangeKm, na);
        expect(new FuelMetrics(150, na, null, null, 0.5, 2., 38.).tankKm, na);
        expect(new FuelMetrics(150, 160, null, null, 0.5, 2., 38.).rangeKm, na);

        Path dir = Files.createTempDirectory("jm23-test");
        Path first = dir.resolve("2000-01-01.csv"), second = dir.resolve("2000-01-02.csv");
        String stop = "t,\"STOP_BOUNDARY\",\"ACC OFF, test\",\"COMMIT_OK\",\"20.1\",\"20.1\",\"100.0\",\"1.0\",\"1.0\",\"0\"";
        String fill = "t,\"CALIBRATION_BASELINE\",\"\",\"COMMIT_OK\",\"20.2\",\"20.1\",\"100.1\",\"20.1\",\"20.1\",\"0\"";
        try {
            expect(TankJournal.findTankStart(dir.toFile(), 20.1, 150), na);
            Files.write(second, Collections.singletonList(fill));
            expect(TankJournal.findTankStart(dir.toFile(), 20.1, 150), na);
            Files.write(first, Collections.singletonList(stop));
            expect(TankJournal.findTankStart(dir.toFile(), 20.1, 150), 100);
            expect(TankJournal.findTankStart(dir.toFile(), 20.2, 150), na);
            expect(TankJournal.findTankStart(dir.toFile(), 20.1, 99), na);
            Files.write(second, Arrays.asList(stop, fill.replace("CALIBRATION_BASELINE", "FULL_TANK"),
                    fill.replace("CALIBRATION_BASELINE", "FULL_TANK_REJECTED"), stop.replace("100.0", "120.0")));
            expect(TankJournal.findTankStart(dir.toFile(), 20.1, 150), 100);
            Files.delete(first);
            Files.write(second, Arrays.asList(stop.replace("COMMIT_OK", "COMMIT_FAILED"), fill));
            expect(TankJournal.findTankStart(dir.toFile(), 20.1, 150), na);
        } finally {
            Files.deleteIfExists(first);
            Files.deleteIfExists(second);
            Files.delete(dir);
        }
        System.out.println(checks + " checks passed");
    }
}
