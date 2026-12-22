package com.limelight;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.imageio.ImageIO;

/** Uses the production tablet parser and decoder against actual QRCoder output. */
public final class TestInvite {
    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
        System.out.println("PASS  " + label);
    }

    private static String decode(BufferedImage image) throws Exception {
        int w = image.getWidth(), h = image.getHeight();
        var source = new RGBLuminanceSource(w, h, image.getRGB(0, 0, w, h, null, 0, w));
        return new QRCodeReader().decode(new BinaryBitmap(new HybridBinarizer(source))).getText();
    }

    private static String test(Path root, String name, String ip) throws Exception {
        BufferedImage image = ImageIO.read(root.resolve(name + ".png").toFile());
        var scanned = decode(image);
        var expected = Files.readString(root.resolve(name + ".txt"));
        check(expected.equals(scanned), name + " QRCoder PNG -> ZXing bytes");
        check(image.getWidth() == 280, name + " WPF preview at 100%");
        for (int scale : new int[]{80, 125, 150}) {
            var preview = ImageIO.read(root.resolve(name + "-" + scale + ".png").toFile());
            check(preview.getWidth() == 280 * scale / 100 && expected.equals(decode(preview)),
                name + " ZXing decode at " + scale + "%");
        }
        OrbitInvite parsed = OrbitInvite.parse(scanned);
        check(parsed != null && ip.equals(parsed.address) && parsed.port == 47989
            && "0012".equals(parsed.pin) && parsed.passphrase.matches("[A-F0-9]{32}")
            && scanned.contains("&passphrase=" + parsed.passphrase + "&name="),
            name + " production OrbitInvite host, PIN and passphrase");
        check(!name.equals("direct") ? parsed.direct == null
            : parsed.direct != null && parsed.direct.matches("[A-F0-9]{64}") &&
              scanned.endsWith("&direct=" + parsed.direct), name + " network credential scope");
        return scanned;
    }

    public static void main(String[] args) throws Exception {
        Path root = Path.of(args[0]);
        String lan = test(root, "lan", "192.168.20.5");
        test(root, "scaling", "192.168.20.5");
        String direct = test(root, "direct", "10.126.126.1");
        check(OrbitInvite.parse(lan.replace("pin=0012", "pin=12")) == null, "reject shortened PIN");
        check(OrbitInvite.parse(direct.replace("10.126.126.1", "192.168.20.5")) == null,
            "reject private network credential on LAN host");
    }
}
