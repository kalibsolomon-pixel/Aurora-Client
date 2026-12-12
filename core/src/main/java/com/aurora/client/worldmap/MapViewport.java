package com.aurora.client.worldmap;

/** Cursor-anchored eased zoom with continuous world/screen coordinates. */
public final class MapViewport {
    public double x, z;
    private double scale = 1, target = 1, anchorX, anchorZ, mouseX, mouseY;
    private boolean zooming;

    public double scale() { return scale; }
    private static double minimum(int width, int height) {
        return Math.max(1 / 16d, Math.sqrt(width * (double) height / 1200d) / 512);
    }
    public void constrainSize(int width, int height) {
        scale = Math.max(scale, minimum(width, height));
        target = scale; zooming = false;
    }
    public double worldX(double screenX, int width) { return x + (screenX - width * .5) / scale; }
    public double worldZ(double screenY, int height) { return z + (screenY - height * .5) / scale; }
    public void zoom(double factor, double sx, double sy, int width, int height) {
        anchorX = worldX(sx, width); anchorZ = worldZ(sy, height);
        mouseX = sx; mouseY = sy;
        // Bound visible tile count at very large GUI viewports without blanking edges.
        target = MapTransform.bounded(target * factor, minimum(width, height), 16);
        zooming = true;
    }
    public void advance(double seconds, int width, int height) {
        if (!zooming) return;
        double amount = 1 - Math.exp(-Math.min(.1, Math.max(0, seconds)) / .07);
        scale = Math.exp(Math.log(scale) + (Math.log(target) - Math.log(scale)) * amount);
        if (Math.abs(scale - target) < .00001) { scale = target; zooming = false; }
        x = anchorX - (mouseX - width * .5) / scale;
        z = anchorZ - (mouseY - height * .5) / scale;
    }
    public void pan(double dx, double dy) {
        x -= dx / scale; z -= dy / scale;
        zooming = false; target = scale;
    }
    public void center(double x, double z) {
        this.x = x; this.z = z; zooming = false; target = scale;
    }

    /** Accept a horizontal pair or the full triple copied by the waypoint manager. */
    public boolean goTo(String coordinates) {
        String[] parts = coordinates.trim().split("[,\\s]+");
        if (parts.length != 2 && parts.length != 3) return false;
        try {
            double x = Double.parseDouble(parts[0]), z = Double.parseDouble(parts[parts.length - 1]);
            if (parts.length == 3 && !Double.isFinite(Double.parseDouble(parts[1]))) return false;
            if (!Double.isFinite(x) || !Double.isFinite(z) || Math.abs(x) > 30_000_000 || Math.abs(z) > 30_000_000)
                return false;
            center(x, z);
            return true;
        } catch (NumberFormatException invalid) {
            return false;
        }
    }
}
