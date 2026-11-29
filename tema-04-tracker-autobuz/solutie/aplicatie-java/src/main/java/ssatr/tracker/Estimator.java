package ssatr.tracker;

import java.time.Duration;
import java.time.Instant;
import java.util.Collection;

/** Calculează cât de aproape este cel mai apropiat autobuz care urmează să ajungă în stație. */
public final class Estimator {

    private Estimator() {}

    /** Rezultatul unei estimări. vehicleLabel este null când nu există vehicul. */
    public record Estimate(Level level, int distM, int etaS, String vehicleLabel) {}

    /**
     * @param vehicles    ultimele poziții ale vehiculelor liniei
     * @param route       traseul sensului ales
     * @param tripId      sensul ales (vehiculele fără trip_id sau cu alt sens sunt ignorate)
     * @param stopAlong   poziția stației pe traseu (m de la început)
     * @param walkS       cât durează utilizatorului să ajungă la stație, în secunde
     */
    public static Estimate estimate(Collection<Vehicle> vehicles, Route route, String tripId,
                                    double stopAlong, int walkS, Instant now) {
        Vehicle best = null;
        double bestDelta = Double.MAX_VALUE;

        for (Vehicle v : vehicles) {
            if (!tripId.equals(v.tripId())) continue;                                   // alt sens / sens necunoscut
            if (Duration.between(v.timestamp(), now).getSeconds() > Config.VEHICLE_MAX_AGE_S) continue; // poziție veche
            double[] p = route.project(v.lat(), v.lon());
            if (p[1] > Config.MAX_OFF_ROUTE_M) continue;                                // prea departe de traseu
            double delta = stopAlong - p[0];                                            // >0: urmează stația
            if (delta < -Config.PASSED_M) continue;                                     // a trecut deja de stație
            if (delta < bestDelta) {
                bestDelta = delta;
                best = v;
            }
        }

        if (best == null) return new Estimate(Level.NONE, 0, 0, null);

        double dist = Math.max(0, bestDelta);
        double kmh = best.speedKmh() >= Config.MIN_SPEED_KMH
                ? Math.min(best.speedKmh(), Config.MAX_SPEED_KMH)
                : Config.DEFAULT_SPEED_KMH;
        double etaS = dist / (kmh / 3.6);

        Level level;
        if (dist <= Config.AT_STOP_M || etaS <= Config.AT_STOP_ETA_S) level = Level.AT_STOP;
        else if (etaS <= walkS + Config.LEAVE_MARGIN_S) level = Level.LEAVE;
        else if (etaS <= walkS + Config.SOON_MARGIN_S) level = Level.SOON;
        else level = Level.FAR;

        return new Estimate(level, (int) Math.round(dist), (int) Math.round(etaS), best.label());
    }
}