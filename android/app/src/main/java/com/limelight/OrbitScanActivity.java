package com.limelight;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import com.journeyapps.barcodescanner.CameraPreview;
import android.view.WindowManager;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.ReaderException;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import com.journeyapps.barcodescanner.BarcodeView;
import com.journeyapps.barcodescanner.DefaultDecoderFactory;

import java.io.IOException;
import java.io.InputStream;
import java.util.Collections;

/** Private scanner. Never sends a pairing URL to a browser, another app, or a log. */
public final class OrbitScanActivity extends AppCompatActivity {
    static final String INVITE = "orbit_invite";
    private BarcodeView camera;
    private TextView hint;
    private boolean readingImage;
    private final ActivityResultLauncher<String> permission =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                hint.setText(granted ? R.string.orbit_scan_hint : R.string.orbit_no_camera);
            });
    private final ActivityResultLauncher<String> chooseImage =
            registerForActivityResult(new ActivityResultContracts.GetContent(), uri -> {
                if (uri == null) return;
                readingImage = true;
                camera.pause();
                findViewById(R.id.orbit_pick).setEnabled(false);
                hint.setText(R.string.orbit_decoding);
                new Thread(() -> {
                    try {
                        String value = readImage(uri);
                        runOnUiThread(() -> handleCode(value));
                    } catch (IOException | ReaderException | SecurityException e) {
                        runOnUiThread(() -> handleCode(null));
                    }
                }, "Orbit QR image").start();
            });

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        setContentView(R.layout.orbit_scan);
        camera = findViewById(R.id.orbit_camera);
        hint = findViewById(R.id.orbit_scan_hint);
        camera.setDecoderFactory(new DefaultDecoderFactory(Collections.singleton(BarcodeFormat.QR_CODE)));
        camera.addStateListener(new CameraPreview.StateListener() {
            public void previewSized() {}
            public void previewStarted() {}
            public void previewStopped() {}
            public void cameraClosed() {}
            public void cameraError(Exception e) { hint.setText(R.string.orbit_no_camera); }
        });
        findViewById(R.id.orbit_cancel).setOnClickListener(v -> finish());
        findViewById(R.id.orbit_pick).setOnClickListener(v -> chooseImage.launch("image/*"));
        if (state == null && !canScan()) permission.launch(Manifest.permission.CAMERA);
    }

    private boolean canScan() {
        return checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
    }

    @Override protected void onResume() {
        super.onResume();
        if (!readingImage) startCamera();
    }

    private void startCamera() {
        if (!canScan()) {
            hint.setText(R.string.orbit_no_camera);
            return;
        }
        camera.decodeSingle(result -> camera.post(() -> handleCode(result.getText())));
        camera.resume();
    }

    @Override protected void onPause() {
        camera.pause();
        super.onPause();
    }

    private void handleCode(String value) {
        if (isFinishing() || isDestroyed()) return;
        if (OrbitInvite.parse(value) != null) {
            setResult(RESULT_OK, new Intent().putExtra(INVITE, value));
            finish();
            return;
        }
        readingImage = false;
        findViewById(R.id.orbit_pick).setEnabled(true);
        hint.setText(R.string.orbit_invalid);
        if (hasWindowFocus() && canScan()) startCamera();
    }

    private String readImage(Uri uri) throws IOException, ReaderException {
        if (!"content".equals(uri.getScheme())) throw new IOException("Expected selected content");
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        try (InputStream input = getContentResolver().openInputStream(uri)) {
            BitmapFactory.decodeStream(input, null, options);
        }
        // Bound memory use before decoding a camera photo. At most 4 MP at working resolution.
        options.inJustDecodeBounds = false;
        options.inSampleSize = 1;
        while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > 2048) {
            options.inSampleSize *= 2;
        }
        Bitmap image;
        try (InputStream input = getContentResolver().openInputStream(uri)) {
            image = BitmapFactory.decodeStream(input, null, options);
        }
        if (image == null) throw new IOException("Unreadable image");
        int width = image.getWidth(), height = image.getHeight();
        int[] pixels = new int[width * height];
        image.getPixels(pixels, 0, width, 0, 0, width, height);
        image.recycle();
        RGBLuminanceSource source = new RGBLuminanceSource(width, height, pixels);
        return new QRCodeReader().decode(new BinaryBitmap(new HybridBinarizer(source))).getText();
    }
}
