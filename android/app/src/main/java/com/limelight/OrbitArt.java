package com.limelight;

import android.animation.ValueAnimator;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.database.ContentObserver;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.util.AttributeSet;
import android.view.Choreographer;
import android.view.MotionEvent;
import android.view.View;

import androidx.core.content.ContextCompat;

import java.util.Random;

import static java.lang.Math.*;

/** Native projection of the Kanzei homepage's first-contact orbital figure.
 * World coordinates follow the 800-unit square. Reuse the projected cross-section
 * bases across all filaments and particles. No allocations on animation frames.
 */
public final class OrbitArt extends View implements Choreographer.FrameCallback {
    private static final int THREADS = 112, STEPS = 180, DUST = 8000;
    public static final int SMOOTH = 0, ECO = 1, STATIC = 2;
    private static final String MOTION_KEY = "motion";
    private static final double TURN = 2 * PI;
    private static final double TILT = .4, ROLL = -.61;
    private static final double CT = cos(TILT), ST = sin(TILT), CR = cos(ROLL), SR = sin(ROLL);
    private static final int ORANGE = 0xfff45a12, INK = 0xff111114, INDIGO = 0xff142a8f;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path dial = new Path();
    private final float[] segments = new float[4 * STEPS];
    // This scratch mesh is only needed while the home screen is visible.
    private Ribbons ribbons;
    private final Section[] rings = new Section[STEPS + 1];
    private final double[] offset = new double[DUST], dustU = new double[DUST],
            dustV = new double[DUST], velocity = new double[DUST];
    private final double[] threadU = new double[THREADS], threadV = new double[THREADS];
    private final byte[] size = new byte[DUST];
    private final int[] count = new int[3];
    private final float[][] points = new float[count.length][];
    private final Section tracer = new Section();
    private long previous;
    private double seconds, nextFrameThreshold;
    private float dx, dy, scale;
    private double x, y, influence, cursorX, cursorY;
    private boolean tracking, visible;
    private int targetFps;
    private final SharedPreferences.OnSharedPreferenceChangeListener motionListener = (prefs, key) -> updateAnimation();
    private final ContentObserver animationScale = new ContentObserver(new Handler(Looper.getMainLooper())) {
        @Override public void onChange(boolean selfChange) { updateAnimation(); }
    };
    private final BroadcastReceiver powerChanges = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) { updateAnimation(); }
    };
    private final DisplayManager.DisplayListener displays = new DisplayManager.DisplayListener() {
        @Override public void onDisplayAdded(int id) {}
        @Override public void onDisplayRemoved(int id) {}
        @Override public void onDisplayChanged(int id) {
            if (targetFps != 0 && getDisplay().getDisplayId() == id) {
                nextFrameThreshold = frameThreshold(getDisplay().getRefreshRate(), targetFps);
            }
        }
    };

    // Home animation is a device preference, independent of the selected streaming profile.
    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences("orbit_home", Context.MODE_PRIVATE);
    }

    public static int motionMode(Context context) {
        return preferences(context).getInt(MOTION_KEY, SMOOTH);
    }

    public static void setMotionMode(Context context, int mode) {
        if (mode < SMOOTH || mode > STATIC) throw new IllegalArgumentException("Unknown motion mode");
        preferences(context).edit().putInt(MOTION_KEY, mode).apply();
    }

    private static final class Section {
        double envelope, radial, depth, a, b, c, d, longitudeCos, longitudeSin;
        double angle, cosAngle, sinAngle, cosDouble, sinDouble;
        // All 8,000 seeds turn by the same angle. Rotate the two basis vectors
        // once per cross-section, keeping the individual seed positions fixed.
        void rotate(double cos, double sin) {
            double oldA = a, oldC = c;
            a = oldA*cos + b*sin;
            b = b*cos - oldA*sin;
            c = oldC*cos + d*sin;
            d = d*cos - oldC*sin;
        }
        void setAngle(double angle) {
            this.angle = angle;
            cosAngle = cos(angle);
            sinAngle = sin(angle);
            cosDouble = cos(2 * angle);
            sinDouble = sin(2 * angle);
            longitudeCos = cos(angle + 1.36);
            longitudeSin = sin(angle + 1.36);
            envelope = sqrt(max(0, sin(angle * .5)));
        }

        // The ring angles are fixed. Apply the common twist by angle addition.
        void twist(double ct, double st) {
            double wave = sinDouble * ct + cosDouble * st;
            double rotation = 1.15 * angle + .13 * wave + .6;
            double radius = envelope * (128 + 7 * (cosAngle * ct + sinAngle * st));
            double flatten = .34 + .16 * (cosDouble * ct - sinDouble * st);
            radial = 226 + 10 * envelope * wave;
            depth = 14 * envelope * (cosDouble * ct + sinDouble * st);
            a = radius * cos(rotation);
            c = radius * sin(rotation);
            b = -c * flatten;
            d = a * flatten;
            rotate(ct, st);
        }
    }

    public OrbitArt(Context context, AttributeSet attrs) {
        super(context, attrs);
        for (int i = 0; i <= STEPS; i++) {
            rings[i] = new Section();
            rings[i].setAngle(TURN * i / STEPS);
        }
        Random random = new Random(597);
        for (int i = 0; i < DUST; i++) {
            offset[i] = random.nextDouble() * TURN;
            double phase = random.nextDouble() * TURN;
            double width = 1 + (random.nextDouble() - .5) * (i % 5 == 0 ? 2.2 : .36);
            dustU[i] = width * cos(phase);
            dustV[i] = width * sin(phase);
            if (i < THREADS) {
                double angle = TURN * i / THREADS;
                double spread = 1 + (width - 1) * .35;
                threadU[i] = spread * cos(angle);
                threadV[i] = spread * sin(angle);
            }
            velocity[i] = .12 + .15 * random.nextDouble();
            size[i] = (byte) (points.length * pow(random.nextDouble(), 3));
            count[size[i]] += 2;
        }
        for (int group = 0; group < points.length; group++) points[group] = new float[count[group]];
        dial.addCircle(388, 366, 319, Path.Direction.CW);
        for (int i = 0; i < 240; i++) {
            double a = TURN * i / 240;
            int end = i % 20 == 0 ? 341 : (i % 5 == 0 ? 333 : 328);
            dial.moveTo((float)(388 + 325*cos(a)), (float)(366 + 325*sin(a)));
            dial.lineTo((float)(388 + end*cos(a)), (float)(366 + end*sin(a)));
        }
        setClickable(true);
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        preferences(getContext()).registerOnSharedPreferenceChangeListener(motionListener);
        getContext().getContentResolver().registerContentObserver(
                Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, animationScale);
        ContextCompat.registerReceiver(getContext(), powerChanges,
                new IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED);
        getContext().getSystemService(DisplayManager.class).registerDisplayListener(displays, getHandler());
    }

    @Override public void onVisibilityAggregated(boolean visible) {
        super.onVisibilityAggregated(visible);
        this.visible = visible;
        resizeMesh();
        updateAnimation();
    }

    @Override public void onWindowFocusChanged(boolean hasWindowFocus) {
        super.onWindowFocusChanged(hasWindowFocus);
        updateAnimation();
    }

    @Override protected void onDetachedFromWindow() {
        visible = false;
        ribbons = null;
        updateAnimation();
        preferences(getContext()).unregisterOnSharedPreferenceChangeListener(motionListener);
        getContext().getContentResolver().unregisterContentObserver(animationScale);
        getContext().unregisterReceiver(powerChanges);
        getContext().getSystemService(DisplayManager.class).unregisterDisplayListener(displays);
        super.onDetachedFromWindow();
    }

    public static int requestedFps(Context context, boolean foreground) {
        if (!foreground || context.getSystemService(PowerManager.class).isPowerSaveMode()) return 0;
        if (Settings.Global.getFloat(context.getContentResolver(), Settings.Global.ANIMATOR_DURATION_SCALE, 1f) <= 0
                || (Build.VERSION.SDK_INT >= 26 && !ValueAnimator.areAnimatorsEnabled())) return 0;
        switch (motionMode(context)) {
            case SMOOTH: return 60;
            case ECO: return 30;
            default: return 0;
        }
    }

    static double frameThreshold(double refreshHz, int targetFps) {
        // Whole refresh periods keep spacing even. Half a period accounts for
        // fractional display clocks and nanosecond rounding.
        return (max(1, round(refreshHz / targetFps)) - .5) / refreshHz;
    }

    private void updateAnimation() {
        int fps = requestedFps(getContext(), visible && hasWindowFocus());
        if (targetFps == fps) return;
        if (targetFps != 0) Choreographer.getInstance().removeFrameCallback(this);
        targetFps = fps;
        previous = 0;
        if (targetFps != 0) {
            nextFrameThreshold = frameThreshold(getDisplay().getRefreshRate(), fps);
            Choreographer.getInstance().postFrameCallback(this);
        } else {
            tracking = false;
            if (influence != 0) {
                influence = 0;
                invalidate();
            }
        }
    }

    @Override public void doFrame(long now) {
        if (targetFps == 0) return;
        // Use the frame clock so late frames skip ahead without queueing redraws.
        double dt = previous == 0 ? 0 : (now - previous) * 1e-9;
        if (previous == 0 || dt >= nextFrameThreshold) {
            seconds += dt;
            influence += ((tracking ? 1 : 0) - influence) * (1 - exp(-9 * dt));
            previous = now;
            invalidate();
        }
        Choreographer.getInstance().postFrameCallback(this);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (scale == 0 || targetFps == 0) return false;
        cursorX = (event.getX() - dx) / scale;
        cursorY = (event.getY() - dy) / scale;
        tracking = event.getActionMasked() != MotionEvent.ACTION_UP &&
                event.getActionMasked() != MotionEvent.ACTION_CANCEL;
        if (event.getActionMasked() == MotionEvent.ACTION_UP) performClick();
        return true;
    }

    @Override public boolean performClick() {
        super.performClick();
        return true;
    }

    private void project(Section s, double u, double v) {
        double radius = s.radial + s.a*u + s.b*v;
        double depth = s.depth + s.c*u + s.d*v;
        double horizontal = radius * s.longitudeCos;
        double vertical = radius * s.longitudeSin * CT - depth * ST;
        double perspective = 1400 / (1400 - radius * s.longitudeSin * ST - depth * CT);
        x = 388 + (horizontal*CR - vertical*SR)*perspective;
        y = 366 + (vertical*CR + horizontal*SR)*perspective;
        if (influence > .001) {
            double tx = cursorX - x, ty = cursorY - y;
            double weight = max(0, 1 - (tx*tx + ty*ty)/40000);
            double pull = .72 * influence * s.envelope * weight * weight * perspective;
            x += (tx - .45*ty) * pull;
            y += (ty + .45*tx) * pull;
        }
    }

    private void loop(double u, double v) {
        project(rings[0], u, v);
        for (int i = 1, index = 0; i <= STEPS; i++) {
            segments[index++] = (float) x;
            segments[index++] = (float) y;
            project(rings[i], u, v);
            segments[index++] = (float) x;
            segments[index++] = (float) y;
        }
    }

    private static float stroke(int i) { return i % 7 == 0 ? 1.5f : .85f; }
    private static int ink(int i) {
        int alpha = (int)(255 * (.66 + .25 * cos(TURN * i / THREADS)));
        return (alpha << 24) | ((i % 3 == 0 ? INK : INDIGO) & 0xffffff);
    }

    // Each cross-section has four points: a transparent edge, two solid
    // points, and another transparent edge. A one-pixel coverage ramp on
    // each side avoids asking the renderer to stroke 20,160 separate lines.
    private static final class Ribbons {
        // Use four batches to halve reusable vertex and index memory. The color
        // table is shared across batches, since each filament has its own tint.
        static final int BATCH = THREADS / 4;
        static final int VERTICES = BATCH * (STEPS + 1) * 4;
        final short[] indices = new short[BATCH * STEPS * 3 * 6];
        final float[] vertices = new float[VERTICES * 2];
        final int[] colors = new int[THREADS * (STEPS + 1) * 4];
        final Paint fill = new Paint();
        float pixel;

        Ribbons() {
            fill.setColor(0xffffffff);
            int k = 0;
            for (int i = 0; i < BATCH; i++) {
                for (int j = 0; j < STEPS; j++) {
                    int row = (i * (STEPS + 1) + j) * 4;
                    for (int v = row; v < row + 3; v++) {
                        indices[k++] = (short)v;
                        indices[k++] = (short)(v + 4);
                        indices[k++] = (short)(v + 1);
                        indices[k++] = (short)(v + 1);
                        indices[k++] = (short)(v + 4);
                        indices[k++] = (short)(v + 5);
                    }
                }
            }
        }

        void resize(float scale) {
            pixel = 1 / scale;
            int k = 0;
            for (int i = 0; i < THREADS; i++) {
                int color = ink(i);
                int alpha = (int)((color >>> 24) * min(1f, stroke(i) * scale));
                int solid = (color & 0xffffff) | (alpha << 24);
                for (int j = 0; j <= STEPS; j++, k += 4) colors[k+1] = colors[k+2] = solid;
            }
        }

        void append(Canvas canvas, int i, float[] line) {
            int index = i % BATCH;
            int k = index * (STEPS + 1) * 8;
            float inner = max(0, (stroke(i) - pixel) * .5f);
            float outer = inner + pixel;
            for (int j = 0; j <= STEPS; j++) {
                int point = j == STEPS ? line.length - 2 : 4 * j;
                int prev = j == 0 ? point : 4 * (j - 1);
                int next = j == STEPS ? point : 4 * j + 2;
                float cx = line[point], cy = line[point + 1];
                float nx = line[prev + 1] - line[next + 1], ny = line[next] - line[prev];
                float length = (float)sqrt(nx * nx + ny * ny);
                if (length > 0) { nx /= length; ny /= length; }
                vertices[k++] = cx - nx * outer;
                vertices[k++] = cy - ny * outer;
                vertices[k++] = cx - nx * inner;
                vertices[k++] = cy - ny * inner;
                vertices[k++] = cx + nx * inner;
                vertices[k++] = cy + ny * inner;
                vertices[k++] = cx + nx * outer;
                vertices[k++] = cy + ny * outer;
            }
            if (index == BATCH - 1) {
                canvas.drawVertices(Canvas.VertexMode.TRIANGLES, vertices.length, vertices, 0,
                        null, 0, colors, i / BATCH * VERTICES, indices, 0, indices.length, fill);
            }
        }
    }

    @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        scale = min(w, h) / 800f;
        dx = (w - 800*scale) / 2;
        dy = (h - 800*scale) / 2;
        resizeMesh();
    }

    private void resizeMesh() {
        if (Build.VERSION.SDK_INT < 29) return;
        if (!visible || scale <= 0) {
            ribbons = null;
            return;
        }
        if (ribbons == null) ribbons = new Ribbons();
        ribbons.resize(scale);
    }

    @Override protected void onDraw(Canvas canvas) {
        if (scale == 0) return;
        double twist = .21 * seconds;
        double ct = cos(twist), st = sin(twist);
        canvas.save();
        canvas.translate(dx, dy);
        canvas.scale(scale, scale);
        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(0x42111114);
        paint.setStrokeWidth(.8f);
        canvas.drawPath(dial, paint);
        for (Section ring : rings) ring.twist(ct, st);
        for (int i = 0; i < THREADS; i++) {
            loop(threadU[i], threadV[i]);
            if (ribbons != null) ribbons.append(canvas, i, segments);
            else {
                paint.setColor(ink(i));
                paint.setStrokeWidth(stroke(i));
                canvas.drawLines(segments, paint);
            }
        }
        count[0] = count[1] = count[2] = 0;
        for (int i = 0; i < DUST; i++) {
            double sample = (offset[i] + seconds*velocity[i]) % TURN * STEPS / TURN;
            int j = (int)sample;
            double u = dustU[i], v = dustV[i];
            project(rings[j], u, v);
            double px = x, py = y;
            project(rings[j + 1], u, v);
            int group = size[i];
            points[group][count[group]++] = (float)(px + (x-px)*(sample-j));
            points[group][count[group]++] = (float)(py + (y-py)*(sample-j));
        }
        paint.setColor(0xb8111114);
        for (int group = 0; group < 3; group++) {
            paint.setStrokeWidth(.65f + group);
            canvas.drawPoints(points[group], 0, count[group], paint);
        }
        paint.setColor(ORANGE);
        paint.setStrokeWidth(2);
        double u = .85*cos(.5), v = .85*sin(.5);
        loop(u, v);
        canvas.drawLines(segments, paint);
        paint.setStyle(Paint.Style.FILL);
        canvas.drawCircle((float)x, (float)y, 7, paint);
        tracer.setAngle((seconds*.48 + 4.5) % TURN);
        tracer.twist(ct, st);
        project(tracer, u, v);
        canvas.drawCircle((float)x, (float)y, 5.8f, paint);
        canvas.restore();
    }
}
