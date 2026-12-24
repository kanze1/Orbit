package com.limelight;

import com.limelight.nvstream.jni.MoonBridge;
import com.limelight.preferences.PreferenceConfiguration;

import org.junit.Test;
import static org.junit.Assert.*;

public class OrbitStreamStatusTest {
    @Test public void distinguishesTargetsFromActiveCodecAndMeteredBitrate() {
        OrbitStreamStatus status = new OrbitStreamStatus("异地直连 · 自动", true, true,
                3200, 2136, 59.94f, 12500, PreferenceConfiguration.FRAME_PACING_BALANCED);
        String text = status.describe(MoonBridge.VIDEO_FORMAT_AV1_MAIN10, 4);
        assertTrue(text.contains("异地直连 · 自动"));
        assertTrue(text.contains("计费网络"));
        assertFalse(text.contains("非计费网络"));
        assertTrue(text.contains("虚拟扩展"));
        assertTrue(text.contains("画面目标　3200 × 2136 · 59.94 FPS"));
        assertTrue(text.contains("码率目标　12.5 Mbps"));
        assertTrue(text.contains("实际编码　AV1 · 10 位"));
        assertTrue(text.contains("平均解码　4 ms"));
        assertFalse(text.contains("HDR"));
    }

    @Test public void withoutDecoderSamplesDoesNotInventCodecOrZeroLatency() {
        OrbitStreamStatus status = new OrbitStreamStatus("局域网 · 手动", false, false,
                1920, 1080, 120f, 60000, PreferenceConfiguration.FRAME_PACING_MIN_LATENCY);
        String text = status.describe(0, 0);
        assertTrue(text.contains("局域网 · 手动"));
        assertTrue(text.contains("非计费网络"));
        assertTrue(text.contains("当前屏"));
        assertTrue(text.contains("120 FPS"));
        assertTrue(text.contains("低延迟"));
        assertTrue(text.contains("尚未确认"));
        assertFalse(text.contains("平均解码"));
        assertFalse(text.contains("HEVC"));
    }

    @Test public void capabilityMaskIsNotANegotiatedFormat() {
        assertEquals("H.264", OrbitStreamStatus.codec(MoonBridge.VIDEO_FORMAT_H264));
        assertEquals("HEVC", OrbitStreamStatus.codec(MoonBridge.VIDEO_FORMAT_H265));
        assertEquals("HEVC · 10 位", OrbitStreamStatus.codec(MoonBridge.VIDEO_FORMAT_H265_MAIN10));
        assertEquals("AV1", OrbitStreamStatus.codec(MoonBridge.VIDEO_FORMAT_AV1_MAIN8));
        assertEquals("尚未确认", OrbitStreamStatus.codec(
                MoonBridge.VIDEO_FORMAT_H265 | MoonBridge.VIDEO_FORMAT_H264));
    }
}
