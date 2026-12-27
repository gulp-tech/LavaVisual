package tech.gulp.lavavisual.ui;

/** Frame-rate independent smoothing: the same motion at 30, 60 or 144 fps. */
public final class Motion {
    private Motion() { }

    /** Exponential approach; lambda is the rate (about 10-20 for UI). */
    public static double damp(double current, double target, double lambda, double dt) {
        if (dt <= 0) return current;
        return target + (current - target) * Math.exp(-lambda * dt);
    }

    /** One frame of damp as a 0..1 factor, to multiply a remaining distance. */
    public static double factor(double lambda, double dt) {
        return dt <= 0 ? 0 : 1 - Math.exp(-lambda * Math.min(dt, 0.1));
    }

    public static double easeOutCubic(double t) {
        double c = Math.clamp(t, 0, 1);
        return 1 - (1 - c) * (1 - c) * (1 - c);
    }

    /** Overshoots a little at the end; keep the strength low for knobs and markers. */
    public static double easeOutBack(double t, double strength) {
        double c = Math.clamp(t, 0, 1) - 1;
        return 1 + (strength + 1) * c * c * c + strength * c * c;
    }

    /** Little spring with velocity, so changing the target mid-flight keeps the motion. */
    public static final class Spring {
        private double value, velocity;

        public Spring() { }

        public Spring(double start) { value = start; }

        public double get() { return value; }

        public void set(double next) { value = next; velocity = 0; }

        /** stiffness about 120-220, dampingRatio 1 = no overshoot, 0.7 = a small settle bounce. */
        public double update(double dt, double target, double stiffness, double dampingRatio) {
            if (dt <= 0) return value;
            dt = Math.min(dt, 0.05);
            double omega = Math.sqrt(stiffness);
            double accel = stiffness * (target - value) - 2 * dampingRatio * omega * velocity;
            velocity += accel * dt;
            value += velocity * dt;
            if (Math.abs(target - value) < 0.001 && Math.abs(velocity) < 0.01) {
                value = target;
                velocity = 0;
            }
            return value;
        }
    }
}
