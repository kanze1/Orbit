package com.limelight;

import com.limelight.nvstream.jni.MoonBridge;
import com.limelight.preferences.OrbitQuality;
import com.limelight.preferences.PreferenceConfiguration;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Immutable launch targets. Only the decoder can tell us which codec was negotiated. */
final class OrbitStreamStatus {
    final String plan;
    private final String targets;

    OrbitStreamStatus(String plan, boolean metered, boolean virtualDisplay,
                      int width, int height, float fps, int kbps, int framePacing) {
        this.plan = plan;
        String rate = new BigDecimal(Float.toString(fps)).setScale(3, RoundingMode.HALF_UP)
                .stripTrailingZeros().toPlainString();
        targets = "连接方案　" + plan
                + "\n启动网络　" + (metered ? "计费网络" : "非计费网络")
                + "\n显示请求　" + (virtualDisplay ? "虚拟扩展" : "当前屏")
                + "\n画面目标　" + width + " × " + height + " · " + rate + " FPS"
                + "\n码率目标　" + OrbitQuality.mbps(kbps) + " Mbps"
                + "\n帧率策略　" + pacing(framePacing);
    }

    private static String pacing(int mode) {
        switch (mode) {
            case PreferenceConfiguration.FRAME_PACING_MIN_LATENCY: return "低延迟";
            case PreferenceConfiguration.FRAME_PACING_BALANCED: return "均衡";
            case PreferenceConfiguration.FRAME_PACING_CAP_FPS: return "限制帧率";
            case PreferenceConfiguration.FRAME_PACING_MAX_SMOOTHNESS: return "流畅优先";
            default: return "未知";
        }
    }

    static String codec(int format) {
        String name;
        switch (format) {
            case MoonBridge.VIDEO_FORMAT_H264: return "H.264";
            case MoonBridge.VIDEO_FORMAT_H265:
            case MoonBridge.VIDEO_FORMAT_H265_MAIN10: name = "HEVC"; break;
            case MoonBridge.VIDEO_FORMAT_AV1_MAIN8:
            case MoonBridge.VIDEO_FORMAT_AV1_MAIN10: name = "AV1"; break;
            default: return "尚未确认";
        }
        // A 10-bit stream can also be SDR.
        return (format & MoonBridge.VIDEO_FORMAT_MASK_10BIT) != 0 ? name + " · 10 位" : name;
    }

    String describe(int format, int averageDecodeMs) {
        String details = targets + "\n\n实际编码　" + codec(format);
        // The renderer returns zero both before its first sample and below 1 ms.
        if (averageDecodeMs > 0) details += "\n平均解码　" + averageDecodeMs + " ms";
        return details;
    }
}
