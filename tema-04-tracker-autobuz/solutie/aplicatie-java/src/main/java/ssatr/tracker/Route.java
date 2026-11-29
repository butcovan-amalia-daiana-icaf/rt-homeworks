package ssatr.tracker;

import java.util.List;

/**
 * Traseul unui sens de linie, ca polilinie (listă de puncte lat/lon).
 * Permite să aflăm „distanța parcursă pe traseu” până la un punct: proiectăm
 * punctul pe cel mai apropiat segment al traseului. Diferența dintre poziția
 * stației și poziția autobuzului pe traseu este distanța rămasă.
 */
public final class Route {

    private static final double R = 6_371_000.0; // raza Pământului, m

    private final double[] lat;
    private final double[] lon;
    private final double[] cum; // distanța cumulată de la începutul traseului, m

    /** @param points lista de puncte {latitudine, longitudine}, în ordinea traseului */
    public Route(List<double[]> points) {
        if (points.size() < 2) throw new IllegalArgumentException("Traseul are mai putin de 2 puncte");
        int n = points.size();
        lat = new double[n];
        lon = new double[n];
        cum = new double[n];
        for (int i = 0; i < n; i++) {
            lat[i] = points.get(i)[0];
            lon[i] = points.get(i)[1];
            if (i > 0) cum[i] = cum[i - 1] + haversine(lat[i - 1], lon[i - 1], lat[i], lon[i]);
        }
    }

    public double length() {
        return cum[cum.length - 1];
    }

    /**
     * Proiectează un punct pe traseu.
     *
     * @return {distanța de la începutul traseului până la proiecție (m),
     *          distanța dintre punct și traseu (m)}
     */
    public double[] project(double plat, double plon) {
        // aproximare plană locală (suficient de bună pe distanțe de câțiva km)
        double ky = Math.toRadians(1) * R;
        double kx = ky * Math.cos(Math.toRadians(plat));

        double bestOff = Double.MAX_VALUE;
        double bestAlong = 0;
        for (int i = 0; i < lat.length - 1; i++) {
            // punctul P este originea; A și B sunt capetele segmentului
            double ax = (lon[i] - plon) * kx, ay = (lat[i] - plat) * ky;
            double bx = (lon[i + 1] - plon) * kx, by = (lat[i + 1] - plat) * ky;
            double dx = bx - ax, dy = by - ay;
            double len2 = dx * dx + dy * dy;
            double t = len2 == 0 ? 0 : -(ax * dx + ay * dy) / len2;
            t = Math.max(0, Math.min(1, t));
            double off = Math.hypot(ax + t * dx, ay + t * dy);
            if (off < bestOff) {
                bestOff = off;
                bestAlong = cum[i] + t * (cum[i + 1] - cum[i]);
            }
        }
        return new double[] {bestAlong, bestOff};
    }

    static double haversine(double lat1, double lon1, double lat2, double lon2) {
        double p1 = Math.toRadians(lat1), p2 = Math.toRadians(lat2);
        double dp = p2 - p1, dl = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dp / 2) * Math.sin(dp / 2)
                + Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2) * Math.sin(dl / 2);
        return 2 * R * Math.asin(Math.sqrt(a));
    }
}