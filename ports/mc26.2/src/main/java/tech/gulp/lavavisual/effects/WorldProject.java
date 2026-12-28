package tech.gulp.lavavisual.effects;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.joml.Vector4f;

// World-to-screen projection with the frame's own camera matrices, like the waypoint labels.
public final class WorldProject {
    private WorldProject() { }

    /** Returns {ndcX, ndcY, inFront} or null when the point cannot be projected this frame. */
    public static float[] project(Minecraft mc, CameraRenderState camera, double wx, double wy, double wz) {
        if (camera == null || camera.pos == null) return null;
        double ax = wx - camera.pos.x, ay = wy - camera.pos.y, az = wz - camera.pos.z;
        double length = Math.sqrt(ax * ax + ay * ay + az * az);
        if (length > 512) { ax *= 512 / length; ay *= 512 / length; az *= 512 / length; }
        Vector3f view = new Vector3f((float) ax, (float) ay, (float) az);
        if (camera.orientation != null) view.rotate(new Quaternionf(camera.orientation).conjugate());
        else if (camera.viewRotationMatrix != null) camera.viewRotationMatrix.transformDirection(view);
        else return null;
        boolean front = view.z < -0.01f;
        float nx, ny;
        boolean perspective = camera.projectionMatrix != null && Math.abs(camera.projectionMatrix.m23() + 1) < 0.2f;
        if (perspective) {
            Vector4f clip = new Vector4f(view, 1f);
            camera.projectionMatrix.transform(clip);
            float w = Math.max(0.01f, Math.abs(clip.w));
            nx = clip.x / w; ny = clip.y / w;
        } else {
            double tanHalf = Math.tan(Math.toRadians(mc.options.fov().get()) / 2);
            float aspect = (float) mc.getWindow().getWidth() / Math.max(1, mc.getWindow().getHeight());
            float depth = Math.max(0.01f, Math.abs(view.z));
            nx = (float) (view.x / depth / tanHalf / aspect); ny = (float) (view.y / depth / tanHalf);
        }
        return new float[]{nx, ny, front ? 1 : 0};
    }
}
