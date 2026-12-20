package jp.jb23.torqueplugin;

/** One consistent sample. NaN means unavailable and must not be sent as a numeric PID. */
final class FuelMetrics {
    final double odoKm, tankKm, litersPerHour, instantKmPerLiter, averageKmPerLiter, rangeKm;

    FuelMetrics(double odo, double tankStart, Double speed, Double injectorRate,
                double coefficient, Double usedLiters, Double remainingLiters) {
        odoKm = odo;
        tankKm = valid(odo) && valid(tankStart) && odo >= tankStart
                ? odo - tankStart : Double.NaN;
        boolean calibrated = valid(coefficient) && coefficient > 0;
        litersPerHour = calibrated && injectorRate != null && valid(injectorRate)
                ? injectorRate * coefficient : Double.NaN;
        instantKmPerLiter = valid(litersPerHour) && litersPerHour > 0
                && speed != null && speed > 5 && speed <= 255
                ? speed / litersPerHour : Double.NaN;
        averageKmPerLiter = calibrated && tankKm > 0 && usedLiters != null
                && valid(usedLiters) && usedLiters > 0 ? tankKm / usedLiters : Double.NaN;
        // Initial estimate uses this tank, including idling, with no GPS or reserve adjustment.
        rangeKm = valid(averageKmPerLiter) && remainingLiters != null && valid(remainingLiters)
                ? remainingLiters * averageKmPerLiter : Double.NaN;
    }

    static boolean valid(double value) {
        return value >= 0 && value <= Float.MAX_VALUE;
    }
}
