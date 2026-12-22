package com.limelight;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Intent;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.os.Build;
import android.os.CancellationSignal;
import android.os.SystemClock;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.RequiresApi;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.LifecycleOwner;

import java.util.concurrent.TimeUnit;

/** One interactive approval, bound to a single in-memory operation. Never restored from an Intent. */
final class RestartApproval implements DefaultLifecycleObserver {
    private static final long WINDOW = TimeUnit.MINUTES.toMillis(1);
    private final PcView activity;
    private final ActivityResultLauncher<Intent> credentials;
    private CancellationSignal prompt;
    private Runnable pending;
    private long deadline;

    RestartApproval(PcView owner) {
        activity = owner;
        credentials = owner.registerForActivityResult(new ActivityResultContracts.StartActivityForResult(),
                result -> finish(result.getResultCode() == Activity.RESULT_OK));
        owner.getLifecycle().addObserver(this);
    }

    @SuppressWarnings("deprecation")
    void verify(String title, Runnable operation) {
        if (pending != null) return;
        KeyguardManager keyguard = activity.getSystemService(KeyguardManager.class);
        if (keyguard == null || !keyguard.isDeviceSecure()) {
            Toast.makeText(activity, "请先为平板设置锁屏密码，未发送重启请求。", Toast.LENGTH_LONG).show();
            return;
        }
        pending = operation;
        deadline = SystemClock.elapsedRealtime() + WINDOW;
        if (Build.VERSION.SDK_INT >= 30) authenticate(title);
        else {
            Intent confirm = keyguard.createConfirmDeviceCredentialIntent(title, "验证后立即发送本次请求");
            if (confirm == null) finish(false);
            else credentials.launch(confirm);
        }
    }

    @RequiresApi(30)
    private void authenticate(String title) {
        CancellationSignal signal = new CancellationSignal();
        prompt = signal;
        new BiometricPrompt.Builder(activity).setTitle(title)
                .setSubtitle("验证后立即发送本次重启请求")
                .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG |
                        BiometricManager.Authenticators.DEVICE_CREDENTIAL)
                .setConfirmationRequired(true).build()
                .authenticate(signal, activity.getMainExecutor(), new BiometricPrompt.AuthenticationCallback() {
                    @Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result) {
                        if (prompt == signal) finish(true);
                    }
                    @Override public void onAuthenticationError(int code, CharSequence message) {
                        if (prompt == signal) finish(false);
                    }
                });
    }

    private void finish(boolean accepted) {
        Runnable operation = pending;
        pending = null;
        prompt = null;
        if (operation == null || activity.isFinishing() || activity.isDestroyed()) return;
        if (accepted && SystemClock.elapsedRealtime() < deadline) operation.run();
        else Toast.makeText(activity, "验证取消或已超时，未发送重启请求。", Toast.LENGTH_LONG).show();
    }

    @Override public void onDestroy(LifecycleOwner owner) {
        pending = null;
        if (prompt != null) prompt.cancel();
        prompt = null;
    }
}
