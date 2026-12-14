package cn.tongwang.cam;

import android.graphics.*;
import android.hardware.Camera;
import android.os.*;
import java.io.*;
import java.util.List;

/** Legacy preview API keeps the raw NV21 fast path even on inexpensive older devices.
 * Camera operations and JPEG encoding run on a dedicated Looper. */
@SuppressWarnings("deprecation")
final class Lens {
    interface Listener {
        void ready(boolean front, boolean canSwitch, int width, int height);
        void error(String message);
    }

    private final HandlerThread thread = new HandlerThread("camera-preview");
    private final Handler worker;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Listener listener;
    private final ByteArrayOutputStream buffer = new ByteArrayOutputStream(160000);
    private Camera camera;
    private Camera.CameraInfo info;
    private boolean front, hasBoth;
    private int width, height, rotation, screen;
    private volatile int serial;
    private long lastSent, lastSeen;

    Lens(Listener listener) {
        this.listener = listener;
        thread.start();
        worker = new Handler(thread.getLooper());
    }

    void start(SurfaceTexture texture, boolean preferFront, int display, StreamServer server) {
        int id = ++serial;
        worker.post(() -> {
            release();
            if (id != serial) return;
            server.clearFrame();
            try {
                int rear = -1, selfie = -1;
                int count = Camera.getNumberOfCameras();
                info = new Camera.CameraInfo();
                for (int i=0; i<count; i++) {
                    Camera.getCameraInfo(i,info);
                    if (info.facing==Camera.CameraInfo.CAMERA_FACING_BACK && rear<0) rear=i;
                    if (info.facing==Camera.CameraInfo.CAMERA_FACING_FRONT && selfie<0) selfie=i;
                }
                hasBoth = rear>=0 && selfie>=0;
                int selected = preferFront && selfie>=0 || rear<0 ? selfie : rear;
                if (selected < 0) { fail(id,"没有找到可用的摄像头"); return; }
                Camera.getCameraInfo(selected,info);
                front = info.facing==Camera.CameraInfo.CAMERA_FACING_FRONT;
                camera = Camera.open(selected);
                if (id!=serial) { release(); return; }
                camera.setErrorCallback((err,c) -> {
                    if (c==camera && id==serial) fail(id,"摄像头连接中断，请重新开始共享");
                });
                configure();
                orient(display);
                camera.setPreviewTexture(texture);
                int bytes = width * height * 3 / 2;
                camera.setPreviewCallbackWithBuffer((pixels, source) -> {
                    if (id!=serial || source!=camera) return;
                    try {
                        if (pixels==null || pixels.length < bytes) throw new IllegalStateException();
                        long now = SystemClock.elapsedRealtime();
                        if (lastSeen==0) report(id);
                        lastSeen = now;
                        if (server.count()>0 && now-lastSent>=60) {
                            lastSent = now;
                            buffer.reset();
                            YuvImage yuv = new YuvImage(pixels,ImageFormat.NV21,width,height,null);
                            if (!yuv.compressToJpeg(new Rect(0,0,width,height),76,buffer)) throw new IllegalStateException();
                            if (id==serial) server.publish(buffer.toByteArray(),rotation);
                        }
                        if (id==serial) source.addCallbackBuffer(pixels);
                    } catch (RuntimeException e) {
                        fail(id,"无法读取摄像头画面，请重新开始");
                    }
                });
                for (int i=0; i<3; i++) camera.addCallbackBuffer(new byte[bytes]);
                lastSeen = lastSent = 0;
                camera.startPreview();
                worker.postDelayed(new Runnable() {
                    @Override public void run() {
                        if (serial!=id || camera==null) return;
                        if (lastSeen==0 || SystemClock.elapsedRealtime()-lastSeen>8000) {
                            fail(id,"摄像头没有返回画面，请重新开始");
                        } else worker.postDelayed(this,4000);
                    }
                },10000);
            } catch (IOException | RuntimeException e) {
                fail(id,"无法使用摄像头，请检查权限或关闭其他相机应用");
            }
        });
    }

    private void configure() {
        Camera.Parameters p = camera.getParameters();
        Camera.Size best = null;
        double bestScore = Double.POSITIVE_INFINITY;
        for (Camera.Size size : p.getSupportedPreviewSizes()) {
            if (size.width%2!=0 || size.height%2!=0) continue;
            int big = Math.max(size.width,size.height), small = Math.min(size.width,size.height);
            double score = Math.abs(1280-big)+Math.abs(720-small)*1.4;
            if (big>1280 || small>960) score += 1600;
            if (score<bestScore) { best = size; bestScore = score; }
        }
        if (best!=null) p.setPreviewSize(best.width,best.height);
        p.setPreviewFormat(ImageFormat.NV21);
        List<String> modes = p.getSupportedFocusModes();
        if (modes!=null && modes.contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_VIDEO))
            p.setFocusMode(Camera.Parameters.FOCUS_MODE_CONTINUOUS_VIDEO);
        else if (modes!=null && modes.contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE))
            p.setFocusMode(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE);
        try { camera.setParameters(p); }
        catch (RuntimeException e) {
            p = camera.getParameters();
            p.setPreviewFormat(ImageFormat.NV21);
            camera.setParameters(p);
        }
        p = camera.getParameters();
        if (p.getPreviewFormat()!=ImageFormat.NV21) throw new IllegalStateException();
        width = p.getPreviewSize().width;
        height = p.getPreviewSize().height;
    }

    private void orient(int display) {
        screen=display;
        rotation = (info.orientation + (front ? display : -display) + 360)%360;
        // Android mirrors only the front-facing local preview. Send unmirrored frames.
        camera.setDisplayOrientation(front ? (360-rotation)%360 : rotation);
    }

    void updateRotation(int display) {
        int id=serial;
        worker.post(() -> {
            if (id!=serial || camera==null || screen==display) return;
            try { orient(display); if (lastSeen>0) report(id); }
            catch (RuntimeException e) { fail(id,"画面方向调整失败，请重新开始"); }
        });
    }

    private void report(int id) {
        final int w = rotation%180==0 ? width : height, h = rotation%180==0 ? height : width;
        final boolean facing = front, both = hasBoth;
        ui.post(() -> { if (id==serial) listener.ready(facing,both,w,h); });
    }
    private void fail(int id, String message) {
        release();
        ui.post(() -> { if (id==serial) listener.error(message); });
    }
    private void release() {
        Camera c = camera;
        camera = null;
        if (c==null) return;
        try { c.setPreviewCallbackWithBuffer(null); } catch (RuntimeException ignored) {}
        try { c.stopPreview(); } catch (RuntimeException ignored) {}
        try { c.release(); } catch (RuntimeException ignored) {}
    }
    void stop() { serial++; worker.post(this::release); }
    void destroy() { stop(); thread.quitSafely(); }
}
