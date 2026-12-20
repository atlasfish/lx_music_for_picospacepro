import cn.toside.music.mobile.xr.WindowExpansion;
import com.pico.spatial.core.math.EulerAngles;
import com.pico.spatial.core.math.Quat;
import com.pico.spatial.core.math.Vector3;
import java.util.Locale;

// JVM check for the math in PortalArrival.alignWindow and the final stencil.
// This does not exercise live tracking, ECS transforms, rendering or hardware.
class PortalPoseCheck {
    private static final WindowExpansion EXPANSION = WindowExpansion.INSTANCE;
    private static final Vector3 ORIGIN = new Vector3(0.25f, 1.65f, -0.40f);
    private static final float DEPTH = 1.14f;
    private static final double CORNER_SLOPE = Math.tan(Math.toRadians(60));
    private static final double ANGLE_TOLERANCE = 0.002;

    public static void main(String[] args) {
        float[] initialYaws = {-179.9f, -175f, -90f, 0f, 90f, 175f, 179.9f, 180f};
        float[] yawOffsets = {0f, 0.001f, 4f, 9f, 16f, 28f, 35f, 60f, 120f, 179.999f,
            180f, 179.999f, 120f, 35f, 16f, 0f, -16f, -35f, -120f, -179.999f, -180f,
            -179.999f, -120f, -35f, -16f, -4f, -0.001f, 0f};
        float[] pitches = {-78f, -20f, 0f, 13f, 78f};
        float[] rolls = {-65f, -12f, 0f, 17f, 65f};
        float[] travels = {0f, 0.0001f, 0.03f, 0.08f, 0.15f, 0.21f, 0.33f, 0.34f, 0.70f};

        int samples = 0;
        int interpolated = 0;
        int corners = 0;
        double maxUnitError = 0;
        double maxArcError = 0;
        double maxSignError = 0;
        double maxCornerRadius = 0;
        for (float yaw : initialYaws) {
            Quat initial = new EulerAngles(0, yaw, 0).toQuat();
            for (float pitch : pitches) for (float roll : rolls) for (float travel : travels) {
                Quat previousFacing = null;
                Quat previousPose = null;
                double previousWeight = 0;
                for (int i = 0; i < yawOffsets.length; i++) {
                    float headYaw = (yaw + yawOffsets[i] + 540f) % 360f - 180f;
                    Quat facing = new EulerAngles(pitch, headYaw, roll).toQuat();
                    Vector3 center = ORIGIN.plus(new Vector3(travel * 0.6f, travel * 0.48f,
                        (float) (travel * Math.sqrt(1 - 0.6 * 0.6 - 0.48 * 0.48))));
                    Vector3 offset = center.minus(ORIGIN);
                    double arc = angle(initial, facing);
                    for (int frame = 0; frame <= 20; frame++) {
                        float t = frame / 20f;
                        float weight = EXPANSION.follow(t, dot(initial, facing), offset.length());
                        Quat result = pose(initial, facing, weight);
                        Vector3 position = ORIGIN.plus(offset.times(weight));
                        float oppositeWeight = EXPANSION.follow(t, dot(initial, facing.unaryMinus()), offset.length());
                        require(weight >= 0 && weight <= 1 && result.isFinite() && position.isFinite(),
                            "Non-finite or invalid pose");
                        require(weight == oppositeWeight, "Quaternion sign changed follow weight");
                        double unitError = Math.abs(norm(result) - 1);
                        double arcError = Math.max(Math.abs(angle(initial, result) - weight * arc),
                            Math.abs(angle(result, facing) - (1.0 - weight) * arc));
                        double signError = Math.max(
                            angle(result, pose(initial, facing.unaryMinus(), oppositeWeight)),
                            angle(result, pose(initial.unaryMinus(), facing, oppositeWeight)));
                        require(unitError < 0.00001 && arcError < ANGLE_TOLERANCE &&
                            signError < ANGLE_TOLERANCE, "Invalid short-arc interpolation or quaternion sign");
                        maxUnitError = Math.max(maxUnitError, unitError);
                        maxArcError = Math.max(maxArcError, arcError);
                        maxSignError = Math.max(maxSignError, signError);
                        samples++;
                        if (weight > 0 && weight < 1) interpolated++;

                        if (frame == 10) {
                            // Bound the pose step for nearby head orientations, including the yaw wrap.
                            if (previousFacing != null && angle(previousFacing, facing) < 10) {
                                double bound = angle(previousFacing, facing) +
                                    Math.abs(weight - previousWeight) * arc;
                                require(angle(previousPose, result) <= bound + ANGLE_TOLERANCE,
                                    "Pose discontinuity at a nearby head orientation");
                            }
                            previousFacing = facing;
                            previousPose = result;
                            previousWeight = weight;
                        }
                        if (frame == 20) {
                            require(weight == 1 && Vector3.distance(position, center) < 0.000001f,
                                "Final stencil is not aligned with head center");
                            maxCornerRadius = Math.max(maxCornerRadius,
                                cornerRadius(result, position, facing, center));
                            corners += 8;
                        }
                    }
                }
            }
        }
        require(interpolated > 0, "No SDK slerp samples");
        System.out.printf(Locale.ROOT,
            "PASS JVM only: %,d poses (%,d SDK slerp), %,d stereo corners; " +
            "max norm error %.3g, short-arc error %.6f°, sign error %.6f°, normalized corner radius %.6f%n",
            samples, interpolated, corners, maxUnitError, maxArcError, maxSignError, maxCornerRadius);
    }

    // Same branches as PortalArrival.alignWindow.
    private static Quat pose(Quat initial, Quat facing, float weight) {
        if (weight == 0) return initial;
        if (weight == 1) return facing;
        return Quat.slerp(initial, facing, weight);
    }

    private static float dot(Quat a, Quat b) {
        return a.getX() * b.getX() + a.getY() * b.getY() + a.getZ() * b.getZ() + a.getW() * b.getW();
    }

    private static double[] components(Quat q) {
        return new double[]{q.getX(), q.getY(), q.getZ(), q.getW()};
    }

    private static double norm(Quat q) {
        double sum = 0;
        for (double v : components(q)) sum += v * v;
        return Math.sqrt(sum);
    }

    private static double angle(Quat a, Quat b) {
        double[] left = components(a);
        double[] right = components(b);
        double na = norm(a);
        double nb = norm(b);
        double sum = 0;
        double difference = 0;
        for (int i = 0; i < left.length; i++) {
            double u = left[i] / na;
            double v = right[i] / nb;
            sum += (u + v) * (u + v);
            difference += (u - v) * (u - v);
        }
        return Math.toDegrees(4 * Math.atan2(Math.sqrt(Math.min(sum, difference)),
            Math.sqrt(Math.max(sum, difference))));
    }

    private static double cornerRadius(Quat plane, Vector3 position, Quat facing, Vector3 center) {
        float width = EXPANSION.width(1);
        double rx = WindowExpansion.halfWidth * width;
        double ry = WindowExpansion.halfHeight * EXPANSION.height(1, width);
        // The rendered disk is a polygon inscribed in the ellipse.
        double inscribedRadius = Math.cos(Math.PI / WindowExpansion.segments);
        Vector3 planeCenter = position.plus(plane.rotateVector(new Vector3(0, 0, -DEPTH)));
        Quat toPlane = plane.conjugate();
        double largest = 0;
        for (float eye : new float[]{-0.036f, 0.036f}) {
            Vector3 worldEye = center.plus(facing.rotateVector(new Vector3(eye, 0, 0)));
            Vector3 localEye = toPlane.rotateVector(worldEye.minus(planeCenter));
            for (int x : new int[]{-1, 1}) for (int y : new int[]{-1, 1}) {
                Vector3 worldRay = facing.rotateVector(new Vector3(
                    (float) (x * CORNER_SLOPE), (float) (y * CORNER_SLOPE), -1));
                Vector3 localRay = toPlane.rotateVector(worldRay);
                double distance = -(double) localEye.getZ() / localRay.getZ();
                double u = (localEye.getX() + localRay.getX() * distance) / rx;
                double v = (localEye.getY() + localRay.getY() * distance) / ry;
                double radius = Math.hypot(u, v);
                require(distance > 0 && radius < inscribedRadius, "Final stencil clips a stereo corner");
                largest = Math.max(largest, radius);
            }
        }
        return largest;
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
