package com.limelight.nvstream.wol;

import com.limelight.nvstream.http.ComputerDetails;

import org.junit.Test;

import java.util.Arrays;

import static org.junit.Assert.*;

public class WakeOnLanSenderTest {
    @Test public void validatesUnicastMacBeforeCachingOrSending() {
        ComputerDetails pc = new ComputerDetails();
        pc.macAddress = "02:ab:CD:34:56:78";
        assertTrue(ComputerDetails.isWakeMac(pc.macAddress));
        for (String invalid : new String[]{null, "00:00:00:00:00:00", "FF:FF:FF:FF:FF:FF",
                "01:AB:CD:34:56:78", "02:ab:CD:34:56", "02:AB:CD:34:56:gh", "02:ab:CD:34:56:78:90"}) {
            ComputerDetails update = new ComputerDetails();
            update.macAddress = invalid;
            assertFalse(ComputerDetails.isWakeMac(invalid));
            pc.update(update);
            assertEquals("02:ab:CD:34:56:78", pc.macAddress);
        }
    }

    @Test public void emitsExactlySixSyncBytesAndSixteenMacCopies() {
        byte[] payload = WakeOnLanSender.createWolPayload("02:ab:CD:34:56:78");
        assertEquals(102, payload.length);
        assertArrayEquals(new byte[]{-1, -1, -1, -1, -1, -1}, Arrays.copyOf(payload, 6));
        for (int index = 6; index < payload.length; index += 6) {
            assertArrayEquals(new byte[]{2, (byte)0xab, (byte)0xcd, 0x34, 0x56, 0x78},
                    Arrays.copyOfRange(payload, index, index + 6));
        }
    }
}
