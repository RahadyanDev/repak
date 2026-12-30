import id.rahadev.shareapk.ApkEditor;
import id.rahadev.shareapk.ApkSigner;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;

/** Desktop harness: TestClone input.apk output.apk new.package "New Label" icon.png */
public class TestClone {
    public static void main(String[] args) throws Exception {
        File input = new File(args[0]);
        File output = new File(args[1]);
        String newPackage = args[2];
        String newLabel = args[3];
        final BufferedImage icon = ImageIO.read(new File(args[4]));

        ApkEditor.Options options = new ApkEditor.Options();
        options.newPackage = newPackage;
        options.newLabel = newLabel;
        options.isBase = true;
        options.icon = new ApkEditor.IconProvider() {
            public byte[] render(int size, String format, int mode) throws IOException {
                BufferedImage canvas = new BufferedImage(size, size,
                        BufferedImage.TYPE_INT_ARGB);
                Graphics2D g = canvas.createGraphics();
                if (mode == ApkEditor.ICON_FULL) {
                    g.drawImage(icon, 0, 0, size, size, null);
                } else if (mode == ApkEditor.ICON_PADDED) {
                    int inner = (int) (size * 0.66);
                    int off = (size - inner) / 2;
                    g.drawImage(icon, off, off, inner, inner, null);
                }
                g.dispose();
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                String fmt = "jpeg".equals(format) ? "jpg" : "png";
                if ("jpg".equals(fmt)) {
                    BufferedImage rgb = new BufferedImage(size, size,
                            BufferedImage.TYPE_INT_RGB);
                    Graphics2D g2 = rgb.createGraphics();
                    g2.drawImage(canvas, 0, 0, null);
                    g2.dispose();
                    ImageIO.write(rgb, fmt, out);
                } else {
                    ImageIO.write(canvas, fmt, out);
                }
                return out.toByteArray();
            }
        };
        ApkSigner.Identity identity = ApkSigner.loadOrCreate(
                new File("/tmp/clone-test/test.p12"), "kirimapk".toCharArray());
        ApkEditor.Result result = ApkEditor.edit(input, output, options, identity,
                new ApkEditor.Progress() {
                    public void onStage(String stage) {
                        System.out.println("stage: " + stage);
                    }
                });
        System.out.println("iconChanged=" + result.iconChanged);
        for (String note : result.notes) System.out.println("note: " + note);
        System.out.println("wrote " + output + " " + output.length() + " bytes");
    }
}
